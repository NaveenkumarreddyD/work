// Shared by trusted DEV and promotion jobs. Destination settings come from protected SCM.
def deploy(cfg, api, ref, dest, pkg) {
  def target=cfg.targets[dest]
  def dev=dest=='dev'
  def dual=dest in ['preprod','prod']
  if (!target?.control_plane || !target.konnect_addr || !target.token_credential) error("Configure ${dest} target")
  if (!target.approvers || (dual && !target.second_approvers)) error("Configure ${dest} approvers")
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
            def fields=[string(name:'CHANGE_TICKET',description:'Change or incident reference')]
            if (counts.deleting) fields << booleanParam(name:'ALLOW_DELETIONS',defaultValue:false,description:'Authorize deletions shown in this plan')
            def approval=input(message:"Review ${env.BUILD_URL}artifact/${published}/plan.json for ${api} ${ref} → ${dest}",submitter:target.approvers,submitterParameter:'APPROVER',
              parameters:fields)
            if (!(approval.CHANGE_TICKET ==~ /[A-Za-z0-9][A-Za-z0-9_.-]{2,79}/)) error('Valid change reference required')
            deletions=approval.ALLOW_DELETIONS == true
            if (counts.deleting && !deletions) error('Deletions were not authorized')
            if (dual) {
              def second=input(message:"Independent approval for ${api} ${ref} → ${dest}, ticket ${approval.CHANGE_TICKET}, deletions=${deletions}",submitter:target.second_approvers,submitterParameter:'APPROVER')
              def who=second instanceof Map ? second.APPROVER : second
              if (!who || who==approval.APPROVER) error('Two distinct approvers required')
              writeJSON(file:"${evidence}/second-approval.json",json:[approver:who])
            }
            withEnv(["APPROVER=${approval.APPROVER}","TICKET=${approval.CHANGE_TICKET}"]) {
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
