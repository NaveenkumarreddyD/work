// Use a protected SCM ref and restrict job configuration and Replay.
properties([pipelineTriggers([]), disableConcurrentBuilds()])
def starters = currentBuild.getBuildCauses('hudson.model.Cause$UserIdCause')
if (!starters || !starters[0].userId) error('Start this DEV job manually in Jenkins')

node {
  timeout(time:40, unit:'MINUTES') {
    deleteDir()
    try {
      stage('Validate DEV configuration') {
        checkout scm
        sh 'bash scripts/dev.sh validate'
      }
      def apis = readJSON(file:'build/enabled.json', returnPojo:true)
      if (!apis) echo 'Validation passed. No APIs enabled for DEV.'
      for (api in apis) {
        if (!(api ==~ /[a-z][a-z0-9-]{2,62}/)) error('Invalid API identity')
        withEnv(["API=${api}"]) {
          lock(resource:'kong-https---us.api.konghq.com-spire-dev') {
            def credential = [string(credentialsId:'konnect-cicd-dev-token',variable:'DECK_KONNECT_TOKEN')]
            stage("Preview ${api}") {
              withCredentials(credential) { sh 'bash scripts/dev.sh plan "$API"' }
              archiveArtifacts artifacts:"build/${api}/review.json",fingerprint:true
            }
            def plan = readJSON(file:"build/${api}/review.json")
            if (plan.summary.total) {
              stage("Review ${api}") {
                input message:"Review ${env.BUILD_URL}artifact/build/${api}/review.json before applying to spire-dev", submitter:starters[0].userId
              }
            }
            stage("Apply and verify ${api}") {
              withCredentials(credential) { sh 'bash scripts/dev.sh apply "$API"' }
            }
          }
        }
      }
    } finally { deleteDir() }
  }
}
