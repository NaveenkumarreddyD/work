// Manual job, loaded from a protected tooling ref. No webhook or timer.
properties([pipelineTriggers([]), buildDiscarder(logRotator(numToKeepStr:'200'))])
if (!currentBuild.getBuildCauses('hudson.model.Cause$UserIdCause')) {
  error('Start this job manually from Jenkins')
}
node {
  timeout(time:90,unit:'MINUTES') {
    deleteDir()
    try {
      checkout scm
      def cfg=readJSON(file:'pipelines/settings.json')
      if (!cfg.release_registry) error('Configure shared release storage first')
      withEnv(["REGISTRY=${cfg.release_registry}"]) {
        def options=readJSON(text:sh(script:'python3 scripts/catalog.py choices "$REGISTRY"',returnStdout:true))
        if (!options.tags || !options.apis) error('Package a signed release tag first')
        def selection=input(message:'Select release to promote', parameters:[
          choice(name:'API',choices:options.apis.join('\n')),
          choice(name:'RELEASE_TAG',choices:options.tags.join('\n')),
          choice(name:'ENVIRONMENT',choices:'uat\ntraining\npreprod\nprod')
        ])
        def api=selection.API
        def tag=selection.RELEASE_TAG
        def dest=selection.ENVIRONMENT
        if (!(api ==~ /[a-z][a-z0-9-]{2,62}/) || !(tag ==~ /kong-v\d+\.\d+\.\d+(-rc\d+)?/) ||
            !(dest in ['uat','training','preprod','prod'])) error('Invalid selection')
        currentBuild.description="${api} · ${tag} → ${dest}"
        def pkg="${cfg.release_registry}/packages/${tag}/${api}"
        if (!fileExists("${pkg}/manifest.json")) error('Selected API was not packaged in this release')
        def delivery=load 'pipelines/delivery.groovy'
        delivery.deploy(cfg, api, tag, dest, pkg)
      }
    } finally { deleteDir() }
  }
}
