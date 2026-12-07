// Use a protected SCM ref and restrict job configuration and Replay.
properties([pipelineTriggers([]), disableConcurrentBuilds()])
def starters = currentBuild.getBuildCauses('hudson.model.Cause$UserIdCause')
if (!starters || !starters[0].userId) error('Start this DEV job manually in Jenkins')

node {
  timeout(time:40, unit:'MINUTES') {
    deleteDir()
    try {
      def apis, review, target, retirement
      stage('Validate DEV configuration') {
        checkout scm
        sh 'bash scripts/dev.sh validate'
        def renderer = load('pipelines/render.groovy')
        target = renderer.devTarget()
        apis = renderer.buildAll(target)
        def payments = readYaml(file:'environments/nonprod/dev/apis/maximo/payments.yaml')
        retirement = payments.retire == true
        if (retirement) {
          if (!apis.contains('maximo-payments') || payments.variables?.DECK_BACKEND_HOST != 'payments-demo.invalid') {
            error('Retirement requires enabled dummy Maximo Payments in DEV')
          }
          writeYaml(file:'build/maximo-payments/state.yaml', overwrite:true, data:[
            _format_version:'3.0', _info:[select_tags:['owner-maximo-payments']], services:[]])
          apis = ['maximo-payments']
        }
        review = load('pipelines/review.groovy')
      }
      if (!apis) echo 'Validation passed. No APIs enabled for DEV.'
      for (api in apis) {
        if (!(api ==~ /[a-z][a-z0-9-]{2,62}/)) error('Invalid API identity')
        withEnv(["API=${api}", "TARGET_ADDR=${target.konnect_addr}", "TARGET_CP=${target.control_plane}"]) {
          lock(resource:"kong-${target.konnect_addr}-${target.control_plane}".replaceAll(/[^A-Za-z0-9_.-]/, '-')) {
            def credential = [string(credentialsId:target.credential_id,variable:'DECK_KONNECT_TOKEN')]
            stage("Preview ${api}") {
              withCredentials(credential) { sh 'bash scripts/dev.sh plan "$API"' }
              def plan = review.report("build/${api}/plan.json", retirement)
              writeJSON(file:"build/${api}/review.json",json:review.redact(plan),pretty:2)
              archiveArtifacts artifacts:"build/${api}/review.json",fingerprint:true
            }
            def plan = readJSON(file:"build/${api}/review.json", returnPojo:true)
            if (plan.summary.total) {
              stage("Review ${api}") {
                def diff = review.textDiff(plan)
                input ok: retirement ? "Delete dummy Payments" : "Proceed", message:"Review ${api} for ${target.control_plane}\n\n${diff}\n\nFull redacted diff: ${env.BUILD_URL}artifact/build/${api}/review.json", submitter:starters[0].userId
              }
            }
            stage("Apply and verify ${api}") {
              withCredentials(credential) {
                sh 'bash scripts/dev.sh recheck "$API"'
                def approved = review.report("build/${api}/plan.json", retirement)
                def current = review.report("build/${api}/current.json", retirement)
                if (review.comparable(approved) != review.comparable(current)) error('DEV plan changed. Run a new preview.')
                if (current.summary.total) {
                  sh 'bash scripts/dev.sh sync "$API"'
                  if (review.report("build/${api}/after.json", retirement).summary.total) error('Post-deployment differences remain')
                }
              }
            }
          }
        }
      }
    } finally { deleteDir() }
  }
}
