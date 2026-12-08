// Use a protected SCM ref and restrict job configuration and Replay.
properties([pipelineTriggers([]), disableConcurrentBuilds()])
def starters = currentBuild.getBuildCauses('hudson.model.Cause$UserIdCause')
def starter = starters ? starters[0].userId : null
if (!starter) error('Start this DEV job manually in Jenkins')

node {
  timeout(time:40, unit:'MINUTES') {
    deleteDir()
    try {
      def target, selection, review
      stage('Validate DEV configuration') {
        checkout scm
        sh 'bash scripts/dev.sh validate'
        def dev = load('pipelines/dev.groovy')
        target = dev.devTarget()
        selection = dev.buildAll(target)
        review = load('pipelines/review.groovy')
      }

      if (!selection.apis) echo 'Validation passed. No APIs enabled for DEV.'
      for (api in selection.apis) {
        deployApi(api, target, review, selection.retirement, starter)
      }
    } finally {
      deleteDir()
    }
  }
}

def deployApi(api, target, review, retirement, starter) {
  def folder = "build/${api}"
  def lockName = "kong-${target.konnect_addr}-${target.control_plane}".replaceAll(/[^A-Za-z0-9_.-]/, '-')
  def credential = [string(credentialsId:target.credential_id, variable:'DECK_KONNECT_TOKEN')]

  lock(resource:lockName) {
    withEnv(["API=${api}", "TARGET_ADDR=${target.konnect_addr}", "TARGET_CP=${target.control_plane}"]) {
      def preview
      stage("Preview ${api}") {
        withCredentials(credential) { sh 'bash scripts/dev.sh plan "$API"' }
        preview = review.redact(review.report("${folder}/plan.json", retirement))
        writeJSON(file:"${folder}/review.json", json:preview, pretty:2)
        archiveArtifacts artifacts:"${folder}/review.json", fingerprint:true
      }

      if (preview.summary.total) {
        stage("Review ${api}") {
          def details = "${env.BUILD_URL}artifact/${folder}/review.json"
          input ok: retirement ? 'Delete DEV API' : 'Proceed',
            message: "Review ${api} for ${target.control_plane}\n\n${review.textDiff(preview)}\n\nFull redacted diff: ${details}",
            submitter: starter
        }
      }

      stage("Apply and verify ${api}") {
        withCredentials(credential) {
          sh 'bash scripts/dev.sh recheck "$API"'
          def approved = review.report("${folder}/plan.json", retirement)
          def current = review.report("${folder}/current.json", retirement)
          if (review.comparable(approved) != review.comparable(current)) {
            error('DEV plan changed. Run a new preview.')
          }
          if (current.summary.total) {
            sh 'bash scripts/dev.sh sync "$API"'
            if (review.report("${folder}/after.json", retirement).summary.total) {
              error('Post-deployment differences remain')
            }
          }
        }
      }
    }
  }
}
