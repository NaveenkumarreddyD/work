def checkoutRelease(cfg) {
  if (!cfg.release_registry || !cfg.repository_url || !cfg.scm_credentials_id) error('Configure trusted source repository and read-only SCM credential first')
  def ref
  dir('candidate') {
    checkout([$class:'GitSCM',branches:[[name:'*/main']],userRemoteConfigs:[[url:cfg.repository_url,credentialsId:cfg.scm_credentials_id]],extensions:[[$class:'CloneOption',noTags:false,shallow:false]]])
    def commit=sh(script:'git rev-parse HEAD',returnStdout:true).trim()
    ref="dev-${commit}".toString()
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
    writeJSON(file:'dev-inventory.json',json:packages)
    sh 'python3 scripts/catalog.py inventory "$REGISTRY" dev-inventory.json'
    def summary=[:]
    for (api in packages.keySet().toList()) summary[api]=packages[api] ? 'pending' : 'disabled'
    try {
      for (api in packages.keySet().toList()) {
        if (!packages[api]) continue
        summary[api]='incomplete'
        delivery.deploy(cfg, api, ref, 'dev', "candidate/releases/${ref}/${api}")
        def counts=readJSON(file:"evidence/public/dev/${api}/plan.json").summary
        summary[api]=counts.total ? "created=${counts.creating}, updated=${counts.updating}, deleted=${counts.deleting}".toString() : 'unchanged'
      }
    } finally {
      writeJSON(file:'dev-summary.json',json:summary,pretty:2)
      archiveArtifacts artifacts:'dev-summary.json',fingerprint:true
    }
  }
}

def createReleaseTag(cfg, ref, tag) {
  if (!cfg.tag_push_credential || !cfg.repository_url.startsWith('https://')) {
    error('Configure the GitLab HTTPS repository URL and tag push credential')
  }
  // Use the checkout whose state was just verified in DEV. Never resolve a new main HEAD here.
  dir('candidate') {
    withEnv(["COMMIT=${ref.substring(4)}","TAG=${tag}"]) {
      withCredentials([gitUsernamePassword(credentialsId:cfg.tag_push_credential, gitToolName:'Default')]) {
        sh 'bash ../scripts/create-release-tag.sh "$TAG" "$COMMIT"'
      }
    }
  }
}

def publishTestedRelease(cfg, ref, tag, packages) {
  dir('candidate') {
    for (api in packages.keySet().toList()) {
      withEnv(["DEV_REF=${ref}", "TAG=${tag}", "API=${api}", "REQUIRE_SIGNED_TAG=true"]) {
        sh 'mkdir -p "releases/$TAG" && cp -R "releases/$DEV_REF/$API" "releases/$TAG/$API"'
        sh 'python3 ../scripts/release.py stamp "releases/$TAG/$API" "$TAG" "${DEV_REF#dev-}"'
      }
    }
    archiveArtifacts artifacts:"releases/${tag}/**",fingerprint:true
  }
  registerPackages(cfg,tag,packages,true)
}

return this
