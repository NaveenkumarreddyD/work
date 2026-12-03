// Shared by trusted DEV and promotion jobs. Destination settings come from protected SCM.
def deploy(cfg, api, ref, dest, pkg) {
  def target=cfg.targets[dest]
  def dev=dest=='dev'
  if (!target?.control_plane || !target.konnect_addr || !target.token_credential) error("Configure ${dest} target")
  def reviewers = dev ? null : target.approvers?.trim()
  if (!dev && !reviewers?.tokenize(',')?.any { it.trim() }) error("Configure ${dest} approvers")
  def evidence="evidence/${dest}/${api}"
  def published="evidence/public/${dest}/${api}"
  def token=[string(credentialsId:target.token_credential,variable:'DECK_KONNECT_TOKEN')]
  def lockKey="kong-${target.konnect_addr}-${target.control_plane}".replaceAll('[^A-Za-z0-9_.-]','_')
  lock(resource:lockKey) {
    withEnv(["API=${api}","REF=${ref}","DEST=${dest}","PKG=${pkg}","EVIDENCE=${evidence}",
             "EXPECTED_CP=${target.control_plane}","EXPECTED_ADDR=${target.konnect_addr}",
             "REQUIRE_SIGNED_TAG=true","ALLOW_DELETIONS=false"]) {
      try {
        stage('Verify Release') {
          dir('identity') {
            deleteDir()
            checkout([$class:'GitSCM',branches:[[name:'*/main']],userRemoteConfigs:[[url:cfg.repository_url,credentialsId:cfg.scm_credentials_id]],extensions:[[$class:'CloneOption',noTags:false,shallow:false]]])
            if (dev) {
              sh 'git rev-parse HEAD > ../commit.txt && cp ../commit.txt ../object.txt'
            } else {
              sh 'bash ../scripts/verify-source.sh "$REF" > ../commit.txt && git rev-parse "refs/tags/$REF" > ../object.txt'
            }
          }
          sh 'python3 scripts/release.py identity "$PKG" "$REF" "$(cat commit.txt)" "$(cat object.txt)"'
          sh 'python3 scripts/release.py verify "$PKG" "$API" "$DEST" "$EXPECTED_CP" "$EXPECTED_ADDR"'
          if (!dev) {
            lock(resource:'kong-release-registry') { sh 'python3 scripts/release.py register "$REGISTRY" "$PKG"' }
            sh 'python3 scripts/catalog.py check "$REGISTRY" "$PKG" "$DEST"'
          }
        }
        stage('Preview Changes') {
          withCredentials(token) { sh 'bash scripts/deploy.sh plan "$PKG" "$API" "$DEST" "$EVIDENCE"' }
          sh "python3 scripts/evidence.py '${evidence}' '${published}'"
          archiveArtifacts artifacts:"${published}/plan.json",fingerprint:true
        }
        def counts=readJSON(file:"${published}/plan.json").summary
        echo "${dest}/${api}: create ${counts.creating}, update ${counts.updating}, delete ${counts.deleting}"
        if (dev && counts.deleting) error('DEV deletions require explicit retirement or migration')
        def reviewRequired = !dev || counts.total != 0
        def deletions=false
        if (reviewRequired) {
          stage('Approve Deployment') {
            def prompt=[message:"Review ${env.BUILD_URL}artifact/${published}/plan.json for ${api} ${ref} → ${dest}", submitterParameter:'APPROVER']
            if (dev) {
              def starters=currentBuild.getBuildCauses('hudson.model.Cause$UserIdCause')
              if (starters) {
                if (!starters[0].userId) error('Unable to identify the Jenkins user who started this run')
                prompt.submitter=starters[0].userId
              }
              // A webhook has no Jenkins user. Job/Build permission governs that confirmation.
            } else {
              prompt.submitter=reviewers
              prompt.parameters=[string(name:'CHANGE_TICKET',description:'Change or incident reference')]
              if (counts.deleting) prompt.parameters << booleanParam(name:'ALLOW_DELETIONS',defaultValue:false,description:'Authorize deletions shown in this plan')
            }
            def approval=input(prompt)
            def approver=approval instanceof Map ? approval.APPROVER : approval
            if (!approver) error('Jenkins reviewer identity required')
            def ticket=dev ? "DEV-build-${env.BUILD_NUMBER}" : approval.CHANGE_TICKET
            if (!dev && !(ticket ==~ /[A-Za-z0-9][A-Za-z0-9_.-]{2,79}/)) error('Valid change reference required')
            deletions=!dev && approval.ALLOW_DELETIONS == true
            if (counts.deleting && !deletions) error('Deletions were not authorized')
            withEnv(["APPROVER=${approver}","TICKET=${ticket}"]) {
              sh 'python3 scripts/release.py approve "$PKG" "$EVIDENCE" "$API" "$DEST" "$EXPECTED_CP" "$EXPECTED_ADDR" "$APPROVER" "$TICKET"'
            }
          }
        }
        stage('Deploy and Verify') {
          withEnv(["PHASE=${reviewRequired ? 'apply' : 'verify-only'}","ALLOW_DELETIONS=${deletions}"]) {
            withCredentials(token) { sh 'bash scripts/deploy.sh "$PHASE" "$PKG" "$API" "$DEST" "$EVIDENCE"' }
          }
          sh 'python3 scripts/release.py record "$PKG" "$API" "$DEST" "$EXPECTED_CP" "$EXPECTED_ADDR" "$EVIDENCE" "$BUILD_URL"'
          sh 'python3 scripts/catalog.py record "$REGISTRY" "$PKG" "$DEST" "$EVIDENCE/receipt.json"'
        }
      } finally {
        sh "python3 scripts/evidence.py '${evidence}' '${published}'"
        archiveArtifacts artifacts:"${published}/**",allowEmptyArchive:true,fingerprint:true
      }
    }
  }
}
return this
