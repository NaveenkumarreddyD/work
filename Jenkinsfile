// Load the job and its helpers from the protected tooling ref.
properties([
  parameters([string(name:'SOURCE_REF', defaultValue:'', description:'Manual replay: main, release tag or MR head (full Git ref)')]),
  disableConcurrentBuilds(),
  buildDiscarder(logRotator(numToKeepStr:'100'))
])

node {
  timeout(time:40, unit:'MINUTES') {
    deleteDir()
    try {
      checkout scm
      def workflow = load 'pipelines/validation.groovy'
      def event = workflow.gitlabEvent()
      if (!event) return
      def settings = readJSON(file:'pipelines/settings.json')

      if (event.mergeRequest) {
        stage('Validate Merge Request') { workflow.validateMergeRequest(settings, event.sourceRef) }
        return
      }

      def ref
      def packages
      stage('Verify Source') { ref = workflow.checkoutRelease(settings, event.tag) }
      stage('Validate API Configuration') {
        dir('candidate') { sh 'bash scripts/check.sh scan && bash scripts/check.sh validate' }
      }
      stage('Build API Packages') { packages = workflow.buildPackages(ref) }

      if (event.tag) {
        stage('Publish Tagged Release') { workflow.registerPackages(settings, ref, packages, true) }
      } else {
        stage('Register DEV Packages') { workflow.registerPackages(settings, ref, packages, false) }
        stage('Deploy to DEV') { workflow.deployDev(settings, ref, packages) }
      }
    } finally {
      deleteDir()
    }
  }
}
