// Use a protected SCM ref and restrict job configuration and Replay.
properties([pipelineTriggers([]), disableConcurrentBuilds(), parameters([
  choice(name:'SCOPE', choices:['API','DOMAIN','ALL_ENABLED'], description:'Which enabled DEV APIs to review'),
  string(name:'SELECTION', defaultValue:'', description:'Comma-separated API or domain IDs. Leave blank for ALL_ENABLED.'),
  booleanParam(name:'PREVIEW_ONLY', defaultValue:false, description:'Show live differences without applying')
])])
def starters = currentBuild.getBuildCauses('hudson.model.Cause$UserIdCause')
def starter = starters ? starters[0].userId : null
if (!starter) error('Start this DEV job manually in Jenkins')
def scope = params.SCOPE ?: 'API'
def requested = params.SELECTION ?: ''
if (scope != 'ALL_ENABLED' && !requested.trim()) {
  echo 'Open Build with Parameters and choose a scope and enter its selection.'
  return
}

node {
  timeout(time:40, unit:'MINUTES') {
    deleteDir()
    try {
      def target, selection, review, apis
      stage('Validate DEV configuration') {
        checkout scm
        sh 'bash scripts/dev.sh validate'
        def dev = load('pipelines/dev.groovy')
        target = dev.devTarget()
        selection = dev.buildAll(target)
        review = load('pipelines/review.groovy')
        apis = review.selectApis(scope, requested, selection)
      }

      def retirement = selection.retirement
      def plans = [:]
      def credential = [string(credentialsId:target.credential_id, variable:'DECK_KONNECT_TOKEN')]
      withEnv(["TARGET_ADDR=${target.konnect_addr}", "TARGET_CP=${target.control_plane}"]) {
        stage('Preview changes') {
          for (api in apis) {
            runDeck(api, 'plan', credential)
            plans[api] = review.redact(review.report("build/${api}/plan.json", retirement, true))
            writeJSON(file:"build/${api}/review.json", json:plans[api], pretty:2)
            archiveArtifacts artifacts:"build/${api}/review.json", fingerprint:true
          }
        }

        def summary = review.batchSummary(plans, env.BUILD_URL)
        ansiColor('xterm') { echo review.colorSummary(summary) }
        def changed = apis.findAll { plans[it].summary.total > 0 }
        if (!changed || params.PREVIEW_ONLY) {
          return
        }
        if (!retirement && changed.any { plans[it].summary.deleting }) {
          error('DEV deletions are blocked during normal deployment')
        }

        def totals = summary.readLines().take(2).join('\n')
        stage('Approve deployment') {
          input ok: retirement ? 'Delete DEV API' : 'Apply approved changes',
            message:"Selected APIs: ${apis.join(', ')}\nReview DEV deployment for ${target.control_plane}\nCommit ${env.GIT_COMMIT ?: 'See checkout log'}\n\n${totals}\n\nReview the colored diff: ${env.BUILD_URL}console",
            submitter:starter
        }

        stage('Deploy and verify') {
          def lockName = "kong-${target.konnect_addr}-${target.control_plane}".replaceAll(/[^A-Za-z0-9_.-]/, '-')
          lock(resource:lockName) {
            for (api in apis) {
              runDeck(api, 'recheck', credential)
              def approved = review.report("build/${api}/plan.json", retirement)
              def current = review.report("build/${api}/current.json", retirement)
              if (review.comparable(approved) != review.comparable(current)) {
                error("DEV plan changed for ${api}. Run a new preview.")
              }
            }
            def status = changed.collectEntries { [(it):'Pending'] }
            try {
              for (api in changed) {
                status[api] = 'Apply or verification failed'
                runDeck(api, 'sync', credential)
                if (review.report("build/${api}/after.json", retirement).summary.total) {
                  error("Post-deployment differences remain for ${api}")
                }
                status[api] = 'Applied and verified'
              }
            } finally {
              echo status.collect { api, result -> "${api}: ${result}" }.join('\n')
            }
          }
        }
      }
    } finally {
      deleteDir()
    }
  }
}

def runDeck(api, phase, credential) {
  withEnv(["API=${api}", "PHASE=${phase}"]) {
    withCredentials(credential) { sh 'bash scripts/dev.sh "$PHASE" "$API"' }
  }
}
