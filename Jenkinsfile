// Load the job and its helpers from the protected tooling ref.
properties([
  parameters([
    booleanParam(name:'CREATE_RELEASE_TAG', defaultValue:false, description:'Create a signed release tag after successful DEV deployment'),
    string(name:'RELEASE_VERSION', defaultValue:'', description:'When tagging, enter a version such as kong-v1.2.0')
  ]),
  disableConcurrentBuilds(),
  buildDiscarder(logRotator(numToKeepStr:'100'))
])

node {
  timeout(time:40, unit:'MINUTES') {
    deleteDir()
    try {
      checkout scm
      def workflow = load 'pipelines/validation.groovy'
      if (env.GL_KIND && (env.GL_KIND != 'push' || env.GL_REF != 'refs/heads/main' ||
          env.GL_AFTER == '0000000000000000000000000000000000000000')) return
      def createTag = !env.GL_KIND && params.CREATE_RELEASE_TAG
      def tag = params.RELEASE_VERSION?.trim()
      if (createTag && !(tag ==~ /kong-v\d+\.\d+\.\d+(-rc\d+)?/)) error('Enter a release version such as kong-v1.2.0')
      def settings = readJSON(file:'pipelines/settings.json')

      def ref
      def packages
      stage('Verify Source') { ref = workflow.checkoutRelease(settings) }
      stage('Validate API Configuration') {
        dir('candidate') { sh 'bash scripts/check.sh scan && bash scripts/check.sh validate' }
      }
      stage('Build API Packages') { packages = workflow.buildPackages(ref) }

      stage('Register DEV Packages') { workflow.registerPackages(settings, ref, packages, false) }
      stage('Deploy to DEV') { workflow.deployDev(settings, ref, packages) }
      if (createTag) {
        if (!packages.containsValue(true)) error('Tagging requires at least one successful DEV deployment')
        stage('Create Release Tag') { workflow.createReleaseTag(settings, ref, tag) }
        currentBuild.displayName = "#${env.BUILD_NUMBER} · ${tag}"
        echo "Release tag: ${tag} on ${ref.substring(4)}"
        stage('Publish Tagged Release') { workflow.publishTestedRelease(settings, ref, tag, packages) }
      }
    } finally {
      deleteDir()
    }
  }
}
