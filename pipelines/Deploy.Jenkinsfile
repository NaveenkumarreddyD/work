// Install one protected standalone job per environment. This script is ADMIN-PINNED tooling.
// Set job-level TARGET_ENV to a fixed environment. Users cannot choose credential scope.
def targetEnv=env.TARGET_ENV
if (!(targetEnv in ['dev','uat','training','preprod','prod'])) error('Admin must fix TARGET_ENV on this job')
def fields = [choice(name:'ACTION',choices:['DEPLOY','ROLLBACK'])]
if (targetEnv in ['dev','uat','training']) {
  fields << string(name:'PACKAGE_BUILD',defaultValue:'',description:'Kong/Build number. For UAT or training use the tagged build. Leave empty for rollback.')
}
if (targetEnv=='dev') {
  fields << string(name:'API',defaultValue:'billing-payments',description:'Set automatically for DEV delivery')
}
fields << string(name:'PREVIOUS_BUILD',defaultValue:'',description:'Successful deployment number from the previous environment. For rollback use a known-good deployment in this environment. Automatic DEV leaves this empty.')
fields << string(name:'CHANGE_TICKET',defaultValue:'',description:'Required for manual changes')
fields << booleanParam(name:'ALLOW_DELETIONS',defaultValue:false)
properties([parameters(fields), disableConcurrentBuilds(),buildDiscarder(logRotator(numToKeepStr:'200'))])
if (!(params.ACTION in ['DEPLOY','ROLLBACK'])) error('Invalid action')
node() {
  timeout(time:90,unit:'MINUTES') {
    lock(resource:"kong-delivery-${targetEnv}") {
    deleteDir()
    checkout scm
    def cfg=readJSON(file:'pipelines/settings.json')
    def target=cfg.targets[targetEnv]
    def evidenceDir='evidence/deployment'
    def packageBuild=params.PACKAGE_BUILD
    def api=params.API
    def historyRequired=params.ACTION=='ROLLBACK' || targetEnv!='dev'
    def packageDir
    def ref
    try {
      stage('Retrieve Release') {
        if (historyRequired) {
          if (!(params.PREVIOUS_BUILD ==~ /[1-9][0-9]*/)) error('Successful deployment build number required')
          def predecessor=[uat:'dev',training:'dev',preprod:'uat',prod:'preprod']
          def sourceEnv=params.ACTION=='ROLLBACK' ? targetEnv : predecessor[targetEnv]
          copyArtifacts(projectName:cfg.jobs[sourceEnv],selector:specific(params.PREVIOUS_BUILD),filter:'evidence/public/deployment/receipt.json',target:'previous',fingerprintArtifacts:true)
          def previous=readJSON(file:'previous/evidence/public/deployment/receipt.json')
          if (previous.status!='success' || previous.environment!=sourceEnv) error('Invalid previous deployment receipt')
          api=previous.api
          if (sourceEnv!='dev' || params.ACTION=='ROLLBACK') packageBuild=previous.package_build
        }
        if (!(packageBuild ==~ /[1-9][0-9]*/)) error('Valid package build number required')
        if (!(api ==~ /[a-z][a-z0-9-]{2,62}/)) error('Invalid API')
        copyArtifacts(projectName:cfg.jobs.build,selector:specific(packageBuild),filter:"releases/*/${api}/**",fingerprintArtifacts:true)
        def manifests=findFiles(glob:"releases/*/${api}/manifest.json")
        if (manifests.size()!=1) error('Expected one release manifest for this API in the selected build')
        ref=manifests[0].path.tokenize('/')[1]
        if (!(ref ==~ /kong-v\d+\.\d+\.\d+(-rc\d+)?/) && !(targetEnv=='dev' && ref ==~ /dev-[a-f0-9]{40}/)) error('A protected release tag is required outside DEV')
        packageDir="releases/${ref}/${api}"
        currentBuild.description="${params.ACTION} ${api} · ${ref} → ${targetEnv}"
      }
      def automatic=targetEnv=='dev' && params.ACTION=='DEPLOY' && ref.startsWith('dev-') && !params.ALLOW_DELETIONS
      if (!automatic && !(params.CHANGE_TICKET ==~ /[A-Za-z0-9][A-Za-z0-9_.-]{2,79}/)) error('Change/incident ticket required')
      def manifest=readJSON(file:"${packageDir}/manifest.json")
      if (!(manifest.tier in ['internal','external'])) error('Invalid API tier')
      def cp=target.control_plane
      if (!target.konnect_addr || !cp || !target.token_credential) error('Configure independent trusted target and credentials first')
      // Disabled sample packages are skipped only by automatic DEV; never silently retire live APIs.
      if (automatic && !manifest.environments.dev.enabled) {
        currentBuild.result='NOT_BUILT'
        echo "${api}: DEV disabled; no sync. Existing entities are unchanged."
        return
      }
      if (!automatic && (!target.approvers || (targetEnv in ['preprod','prod'] && !target.second_approvers))) error('Configure approval groups first')
      withEnv(["PACKAGE_BUILD=${packageBuild}","PACKAGE_DIR=${packageDir}","API=${api}","TARGET_ENV=${targetEnv}","EVIDENCE_DIR=${evidenceDir}","EXPECTED_CP=${cp}","EXPECTED_ADDR=${target.konnect_addr}","REF=${ref}","ALLOW_DELETIONS=${params.ALLOW_DELETIONS}","TRUSTED_AUTO_DEV=${automatic}"]) {
        // Fetch data identity on this trusted job; never execute candidate source scripts.
        stage('Verify Release Identity') {
          if (!cfg.repository_url || !cfg.scm_credentials_id || !cfg.release_registry) error('Configure SCM identity and durable append-only release registry')
          dir('identity') {
            checkout([$class:'GitSCM',branches:[[name:'*/main']],userRemoteConfigs:[[url:cfg.repository_url,credentialsId:cfg.scm_credentials_id]],extensions:[[$class:'CloneOption',noTags:false,shallow:false]]])
            withEnv(["REQUIRE_SIGNED_TAG=${cfg.require_signed_tags}"]) {
              if (ref.startsWith('kong-v')) {
                sh 'bash ../scripts/verify-source.sh "$REF" > ../commit.txt; git rev-parse "refs/tags/$REF" > ../object.txt'
              } else {
                if (automatic) {
                  sh 'git rev-parse HEAD > ../commit.txt; cp ../commit.txt ../object.txt'
                } else {
                  sh 'commit=${REF#dev-}; git cat-file -e "$commit^{commit}"; git merge-base --is-ancestor "$commit" origin/main; printf "%s\\n" "$commit" > ../commit.txt; cp ../commit.txt ../object.txt'
                }
                // Reject stale queued automatic DEV builds after a newer main commit appears.
              }
            }
          }
          sh 'python3 scripts/release.py identity "$PACKAGE_DIR" "$REF" "$(cat commit.txt)" "$(cat object.txt)"'
          withEnv(["RELEASE_REGISTRY=${cfg.release_registry}"]) {
            lock(resource:'kong-release-registry') { sh 'python3 scripts/release.py register "$RELEASE_REGISTRY" "$PACKAGE_DIR"' }
          }
          sh 'python3 scripts/release.py verify "$PACKAGE_DIR" "$API" "$TARGET_ENV" "$EXPECTED_CP" "$EXPECTED_ADDR"'
        }
        if (historyRequired) {
          stage('Verify Promotion History') {
            withEnv(["RECEIPT_ACTION=${params.ACTION}"]) {
              sh 'python3 scripts/release.py receipt-check "$PACKAGE_DIR" "$TARGET_ENV" previous/evidence/public/deployment/receipt.json "$RECEIPT_ACTION"'
            }
          }
        }
        // One lock per CP/address across ALL writer jobs, not one lock per API.
        def lockKey="kong-${target.konnect_addr}-${cp}".replaceAll('[^A-Za-z0-9_.-]','_')
        lock(resource:lockKey) {
          withCredentials([string(credentialsId:target.token_credential,variable:'DECK_KONNECT_TOKEN')]) {
              stage('Preview Changes') { sh 'bash scripts/deploy.sh plan "$PACKAGE_DIR" "$API" "$TARGET_ENV" "$EVIDENCE_DIR"' }
              if (!automatic) {
                stage('Approve Deployment') {
                  sh 'python3 scripts/evidence.py "$EVIDENCE_DIR" evidence/public/deployment'
                  archiveArtifacts artifacts:'evidence/public/deployment/plan.json',fingerprint:true
                  def first=input(message:"${params.ACTION} ${ref} ${api} to ${targetEnv}; deletions=${params.ALLOW_DELETIONS}; ${params.CHANGE_TICKET}. Review plan.json.",submitter:target.approvers,submitterParameter:'APPROVER')
                  def approver=first instanceof Map ? first.APPROVER : first
                  if (targetEnv in ['preprod','prod']) {
                    def second=input(message:'Independent production approval',submitter:target.second_approvers,submitterParameter:'APPROVER')
                    def secondApprover=second instanceof Map ? second.APPROVER : second
                    if (secondApprover==approver) error('Two distinct approvers required')
                    writeJSON(file:"${evidenceDir}/second-approval.json",json:[approver:secondApprover])
                  }
                  withEnv(["APPROVER=${approver}","CHANGE_TICKET=${params.CHANGE_TICKET}"]) {
                    sh 'python3 scripts/release.py approve "$PACKAGE_DIR" "$EVIDENCE_DIR" "$API" "$TARGET_ENV" "$EXPECTED_CP" "$EXPECTED_ADDR" "$APPROVER" "$CHANGE_TICKET"'
                  }
                }
              }
              stage('Deploy and Verify') {
                def phase=automatic ? 'auto-dev' : 'apply'
                sh "bash scripts/deploy.sh ${phase} \"\$PACKAGE_DIR\" \"\$API\" \"\$TARGET_ENV\" \"\$EVIDENCE_DIR\""
              }
              stage('Record Deployment') {
                sh 'python3 scripts/release.py record "$PACKAGE_DIR" "$API" "$TARGET_ENV" "$EXPECTED_CP" "$EXPECTED_ADDR" "$EVIDENCE_DIR" "$BUILD_URL"'
              }
          }
        }
      }
    } finally {
      sh 'python3 scripts/evidence.py evidence/deployment evidence/public/deployment'
      archiveArtifacts artifacts:'evidence/public/deployment/**',allowEmptyArchive:true,fingerprint:true
      // Dumped live snapshots must stay on approved encrypted storage, never in these artifacts.
      deleteDir()
    }
  }
}
}
