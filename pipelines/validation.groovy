def gitlabEvent() {
  def sourceRef=params.SOURCE_REF ?: ''
  if (env.GL_KIND) {
    if (env.GL_KIND=='merge_request') {
      if (!(env.GL_ACTION in ['open','reopen','update']) || env.GL_TARGET!='main') return null
      if (!(env.GL_IID ==~ /[1-9][0-9]*/)) error('Invalid merge request number')
      sourceRef="refs/merge-requests/${env.GL_IID}/head".toString()
    } else if (env.GL_KIND in ['push','tag_push']) {
      if (env.GL_AFTER == '0000000000000000000000000000000000000000') return null
      sourceRef=env.GL_REF ?: ''
      if (env.GL_KIND=='push' && sourceRef!='refs/heads/main') return null
      if (env.GL_KIND=='tag_push' && !sourceRef.startsWith('refs/tags/kong-v')) return null
    } else { return null }
  }
  def mr=sourceRef ==~ /refs\/merge-requests\/[1-9][0-9]*\/head/
  def tagged=sourceRef ==~ /refs\/tags\/kong-v\d+\.\d+\.\d+(-rc\d+)?/
  if (!mr && !tagged && sourceRef!='refs/heads/main') error('Supply an explicit MR head, protected main or release tag')
  def releaseTag=tagged ? sourceRef.substring('refs/tags/'.length()) : ''
  return [mergeRequest:mr, sourceRef:sourceRef, tag:releaseTag]
}

def validateMergeRequest(cfg, sourceRef) {
  if (!cfg.repository_url || !cfg.scm_credentials_id || !(cfg.validation_image ==~ /[^\s]+@sha256:[0-9a-f]{64}/)) {
    error('Configure GitLab access and the digest-pinned validation image')
  }
  dir('candidate') {
    checkout([$class:'GitSCM',branches:[[name:'*/validation']],userRemoteConfigs:[[
      url:cfg.repository_url,credentialsId:cfg.scm_credentials_id,refspec:"+${sourceRef}:refs/remotes/origin/validation"
    ]],extensions:[[$class:'CloneOption',noTags:true,shallow:false,honorRefspec:true]]])
    if (env.GL_KIND=='merge_request') {
      def head=sh(script:'git rev-parse HEAD',returnStdout:true).trim()
      if (head!=env.GL_MR_SHA) error('MR revision changed. Validate the latest GitLab event.')
    }
    withEnv(["VALIDATION_IMAGE=${cfg.validation_image}"]) {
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

def checkoutRelease(cfg, releaseTag) {
  if (!cfg.release_registry || !cfg.repository_url || !cfg.scm_credentials_id) error('Configure trusted source repository and read-only SCM credential first')
  // Save trusted helper outside candidate checkout. No code from the tag runs until identity passes.
  def ref
  def verifySource=readFile('scripts/verify-source.sh')
  dir('candidate') {
    checkout([$class:'GitSCM',branches:[[name:'*/main']],userRemoteConfigs:[[url:cfg.repository_url,credentialsId:cfg.scm_credentials_id]],extensions:[[$class:'CloneOption',noTags:false,shallow:false]]])
    writeFile(file:'.git/verify-source.sh',text:verifySource)
    withEnv(["RELEASE_TAG=${releaseTag}",'REQUIRE_SIGNED_TAG=true']) {
      if (releaseTag) {
        def commit=sh(script:'bash .git/verify-source.sh "$RELEASE_TAG"',returnStdout:true).trim()
        if (!(commit ==~ /[a-f0-9]{40}/)) error('Invalid source commit')
        withEnv(["VERIFIED_COMMIT=${commit}"]) { sh 'git checkout --detach "$VERIFIED_COMMIT"' }
        ref = releaseTag
      } else {
        def commit=sh(script:'git rev-parse HEAD',returnStdout:true).trim()
        ref = "dev-${commit}".toString()
      }
    }
  }
  return ref
}

def buildPackages(ref) {
  def packages = [:]
  dir('candidate') {
    def apiNames=sh(script:'python3 scripts/validate.py',returnStdout:true).trim().readLines()
    if (!apiNames) error('No APIs found')
    for (api in apiNames) {
      if (!(api ==~ /[a-z][a-z0-9-]{2,62}/)) error('Invalid API directory')
      withEnv(["REF=${ref}","API=${api}", "REQUIRE_SIGNED_TAG=true"]) {
        sh 'bash scripts/check.sh package "$REF" "$API" "releases/$REF/$API"'
        def m=readJSON(file:"releases/${ref}/${api}/manifest.json")
        packages[api] = m.environments.dev.enabled
      }
    }
    archiveArtifacts artifacts:'releases/**', fingerprint:true
  }
  return packages
}

def registerPackages(cfg, ref, packages, publish) {
  withEnv(["REGISTRY=${cfg.release_registry}"]) {
    lock(resource:'kong-release-registry') {
      for (api in packages.keySet().toList()) {
        withEnv(["PKG=candidate/releases/${ref}/${api}"]) {
          sh 'python3 scripts/release.py register "$REGISTRY" "$PKG"'
          if (publish) sh 'python3 scripts/catalog.py publish "$REGISTRY" "$PKG"'
        }
      }
    }
  }
}

def deployDev(cfg, ref, packages) {
  def delivery=load 'pipelines/delivery.groovy'
  withEnv(["REGISTRY=${cfg.release_registry}"]) {
    for (api in packages.keySet().toList()) {
      if (packages[api]) delivery.deploy(cfg, api, ref, 'dev', "candidate/releases/${ref}/${api}")
    }
  }
}

return this
