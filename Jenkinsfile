// Standalone job loaded from a protected tooling ref. Webhook fields come from GitLab.
properties([parameters([string(name:'SOURCE_REF', defaultValue:'', description:'Manual replay: full protected main, release tag or MR head ref')]),
  disableConcurrentBuilds(), buildDiscarder(logRotator(numToKeepStr:'100'))])
def sourceRef=params.SOURCE_REF ?: ''
if (env.GL_KIND) {
  if (env.GL_KIND=='merge_request') {
    if (!(env.GL_ACTION in ['open','reopen','update']) || env.GL_TARGET!='main') return
    if (!(env.GL_IID ==~ /[1-9][0-9]*/)) error('Invalid merge request number')
    sourceRef="refs/merge-requests/${env.GL_IID}/head".toString()
  } else if (env.GL_KIND in ['push','tag_push']) {
    if (env.GL_AFTER == '0000000000000000000000000000000000000000') return
    sourceRef=env.GL_REF ?: ''
    if (env.GL_KIND=='push' && sourceRef!='refs/heads/main') return
    if (env.GL_KIND=='tag_push' && !sourceRef.startsWith('refs/tags/kong-v')) return
  } else { return }
}
def mr=sourceRef ==~ /refs\/merge-requests\/[1-9][0-9]*\/head/
def tagged=sourceRef ==~ /refs\/tags\/kong-v\d+\.\d+\.\d+(-rc\d+)?/
if (!mr && !tagged && sourceRef!='refs/heads/main') error('Supply an explicit MR head, protected main or release tag')
def releaseTag=tagged ? sourceRef.substring('refs/tags/'.length()) : ''
def cfg
def apiNames=[]
def enabledDev=[]
def ref
node() {
  timeout(time:40,unit:'MINUTES') {
    deleteDir()
    checkout scm
    cfg=readJSON(file:'pipelines/settings.json')
    if (mr) {
      if (!cfg.repository_url || !cfg.scm_credentials_id || !(cfg.validation_image ==~ /[^\s]+@sha256:[0-9a-f]{64}/)) {
        error('Configure GitLab access and the digest-pinned validation image')
      }
      try {
        dir('candidate') {
          checkout([$class:'GitSCM',branches:[[name:'*/validation']],userRemoteConfigs:[[
            url:cfg.repository_url,credentialsId:cfg.scm_credentials_id,refspec:"+${sourceRef}:refs/remotes/origin/validation"
          ]],extensions:[[$class:'CloneOption',noTags:true,shallow:false,honorRefspec:true]]])
          if (env.GL_KIND=='merge_request') {
            def head=sh(script:'git rev-parse HEAD',returnStdout:true).trim()
            if (head!=env.GL_MR_SHA) error('MR revision changed. Validate the latest GitLab event.')
          }
          withEnv(["VALIDATION_IMAGE=${cfg.validation_image}"]) {
            stage('Validate Merge Request') {
              sh '''#!/usr/bin/env bash
                set -euo pipefail
                git archive HEAD | docker run --rm -i --network none --read-only \
                  --cap-drop ALL --security-opt no-new-privileges --user 65534:65534 \
                  --pids-limit 256 --memory 2g --cpus 2 --tmpfs /tmp:exec,size=1g,mode=1777 \
                  --env HOME=/tmp --entrypoint bash "$VALIDATION_IMAGE" -euc \
                  'cd "$(mktemp -d)"; tar xf -; bash scripts/check.sh scan; bash scripts/check.sh validate'
              '''
            }
          }
        }
      } finally { deleteDir() }
      return
    }
    if (!cfg.release_registry || !cfg.repository_url || !cfg.scm_credentials_id) error('Configure trusted source repository and read-only SCM credential first')
    // Save trusted helper outside candidate checkout. No code from the tag runs until identity passes.
    def verifySource=readFile('scripts/verify-source.sh')
    dir('candidate') {
      checkout([$class:'GitSCM',branches:[[name:'*/main']],userRemoteConfigs:[[url:cfg.repository_url,credentialsId:cfg.scm_credentials_id]],extensions:[[$class:'CloneOption',noTags:false,shallow:false]]])
      writeFile(file:'.git/verify-source.sh',text:verifySource)
      withEnv(["RELEASE_TAG=${releaseTag}",'REQUIRE_SIGNED_TAG=true']) {
        if (releaseTag) {
          def commit=sh(script:'bash .git/verify-source.sh "$RELEASE_TAG"',returnStdout:true).trim()
          if (!(commit ==~ /[a-f0-9]{40}/)) error('Invalid source commit')
          withEnv(["VERIFIED_COMMIT=${commit}"]) { sh 'git checkout --detach "$VERIFIED_COMMIT"' }
          ref=releaseTag
        } else {
          def commit=sh(script:'git rev-parse HEAD',returnStdout:true).trim()
          ref="dev-${commit}"
        }
        stage('Validate Release Source') {
          sh 'bash scripts/check.sh scan && bash scripts/check.sh validate'
        }
        stage('Build Release') {
          apiNames=sh(script:'python3 scripts/validate.py',returnStdout:true).trim().readLines()
          if (!apiNames) error('No APIs found')
          for (api in apiNames) {
            if (!(api ==~ /[a-z][a-z0-9-]{2,62}/)) error('Invalid API directory')
            withEnv(["REF=${ref}","API=${api}"]) {
              sh 'bash scripts/check.sh package "$REF" "$API" "releases/$REF/$API"'
              def m=readJSON(file:"releases/${ref}/${api}/manifest.json")
              if (m.environments.dev.enabled) enabledDev.add(api)
            }
          }
        }
      }
      // Retain identical environment-specific bytes for every promotion. Artifact paths are data only.
      archiveArtifacts artifacts:'releases/**',fingerprint:true
    }
    try {
      def delivery=load 'pipelines/delivery.groovy'
      withEnv(["REGISTRY=${cfg.release_registry}", "REQUIRE_SIGNED_TAG=true"]) {
        for (api in apiNames) {
          def pkg="candidate/releases/${ref}/${api}"
          withEnv(["PKG=${pkg}"]) {
            lock(resource:'kong-release-registry') {
              sh 'python3 scripts/release.py register "$REGISTRY" "$PKG"'
              if (releaseTag) sh 'python3 scripts/catalog.py publish "$REGISTRY" "$PKG"'
            }
          }
          if (!releaseTag && enabledDev.contains(api)) {
            delivery.deploy(cfg, api, ref, 'dev', pkg)
          }
        }
      }
    } finally {
      deleteDir()
    }
  }
}
