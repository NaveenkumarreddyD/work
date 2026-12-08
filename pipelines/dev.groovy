// Jenkins Pipeline Utility Steps read the repository YAML. decK generates and validates the state.
def requireValue(ok, message) { if (!ok) error(message) }

def expand(value, vars) {
  if (value instanceof Map) return value.collectEntries { k, v -> [(k): expand(v, vars)] }
  if (value instanceof List) return value.collect { expand(it, vars) }
  if (value instanceof String && value.startsWith('${{')) {
    def key = value.tokenize('"')[1]
    requireValue(vars.containsKey(key), "Missing environment setting: ${key}")
    return vars[key]
  }
  return value
}

def localRefs(value) {
  if (value instanceof List) value.each { localRefs(it) }
  if (value instanceof Map) value.each { k, v ->
    if (k == '$ref') requireValue(v instanceof String && v.startsWith('#/'), 'Bundle external OpenAPI references first')
    localRefs(v)
  }
}

def devTarget() {
  def target = readYaml(file:'environments/nonprod/dev/target.yaml')
  requireValue(target.control_plane == 'spire-dev' && target.konnect_addr == 'https://us.api.konghq.com' && target.enabled instanceof Boolean, 'Invalid DEV target')
  requireValue(target.credential_id instanceof String && target.credential_id ==~ /[A-Za-z0-9_.-]+/, 'Invalid DEV credential ID')
  return target
}

def buildAll(target) {
  def enabled = []
  def retirements = []
  def retirementPolicy = readYaml(file:'governance/retirement-policy.yaml').dev.apis
  def seen = []
  def paths = []
  def files = findFiles(glob:'apis/*/*/metadata.yaml')
  requireValue(files.size() > 0, 'No APIs found')
  def folders = files.collect { it.path - '/metadata.yaml' }.toSet()
  def contracts = findFiles(glob:'apis/*/*/openapi.yaml').collect { it.path - '/openapi.yaml' }.toSet()
  def overlays = findFiles(glob:'environments/nonprod/dev/apis/*/*.yaml').collect {
    (it.path - 'environments/nonprod/dev/').replaceFirst(/\.yaml$/, '')
  }.toSet()
  requireValue(folders == contracts && folders == overlays, 'Each DEV API needs matching metadata, OpenAPI and environment settings')
  for (entry in files) {
    def parts = entry.path.tokenize('/')
    def domain = parts[1], name = parts[2]
    def meta = readYaml(file:entry.path)
    def api = "${domain}-${name}".toString()
    requireValue(meta.domain == domain && meta.name == name && meta.owner && meta.team, 'Invalid API metadata')
    requireValue(api ==~ /[a-z][a-z0-9-]{2,62}/, 'Invalid gateway name')
    requireValue(!seen.contains(api), "Duplicate gateway name: ${api}")
    seen << api
    def spec = readYaml(file:"apis/${domain}/${name}/openapi.yaml")
    localRefs(spec)
    requireValue(spec.openapi?.startsWith('3.') && spec.paths, 'OpenAPI 3 paths required')
    spec.paths.keySet().findAll { it.startsWith('/') }.each { path ->
      def normalized = path.replaceAll(/\{[^}]+\}/, '{}')
      requireValue(!paths.contains(normalized), "Overlapping path: ${path}")
      paths << normalized
    }
    def overlay = readYaml(file:"environments/nonprod/dev/apis/${domain}/${name}.yaml")
    requireValue(overlay.enabled instanceof Boolean, 'API enabled must be boolean')
    def active = target.enabled && overlay.enabled
    def policy = retirementPolicy[api]
    render(api, spec, meta, overlay, active, policy)
    requireValue(!overlay.containsKey('retire') || overlay.retire instanceof Boolean, 'API retire must be boolean')
    if (overlay.retire) {
      requireValue(active && isDemoBackend(meta, overlay, policy), 'Retirement requires an enabled DEV API with an approved demo backend')
      retirements << api
    }
    if (active) enabled << api
  }
  if (retirements) {
    requireValue(retirements.size() == 1, "Retire one DEV API per build")
    def api = retirements.first()
    def path = "build/${api}/state.yaml"
    def state = readYaml(file:path)
    state.services = []
    writeYaml(file:path, overwrite:true, data:state)
    return [apis:retirements, retirement:retirementPolicy[api] + [api:api]]
  }
  return [apis:enabled, retirement:false]
}

def isDemoBackend(meta, overlay, policy) {
  return policy && (meta.tier ?: 'internal') == 'internal' &&
    overlay.variables?.DECK_BACKEND_HOST == policy.backend_host
}

def render(api, spec, meta, overlay, active, demoPolicy) {
  def tag = "owner-${api}".toString()
  def dirName = "build/${api}"
  sh "mkdir -p build/${api}"
  def vars = overlay.variables
  def tier = meta.tier ?: 'internal'
  requireValue(tier in ['internal','external'], 'Unknown tier')
  def dummy = isDemoBackend(meta, overlay, demoPolicy)
  requireValue(vars.DECK_BACKEND_HOST ==~ /[A-Za-z0-9.-]+/ && vars.DECK_BACKEND_PORT instanceof Integer && vars.DECK_BACKEND_PORT in 1..65535, 'Invalid backend')
  if (active) {
    def checked = [meta, vars.findAll { key, value -> key != 'DECK_BACKEND_HOST' }].toString().toUpperCase()
    requireValue(!['REPLACE_', '.INVALID', 'CHANGE_ME', 'YOUR_'].any { checked.contains(it) }, 'Replace placeholders before enabling deployment')
  }
  def original = writeYaml(returnText:true, data:spec)
  def source = spec + ['x-kong-name':api]
  writeYaml(file:"${dirName}/source.yaml", data:source)
  sh "bash scripts/dev.sh generate ${api}"
  def state = readYaml(file:"${dirName}/generated.yaml")
  requireValue(!state.remove('upstreams') && state.services?.size()==1 && !(state.keySet() - ['_format_version','services','_info']), 'Expected one scoped Service')
  def svc = state.services[0]
  requireValue(svc.name == api && svc.tags == [tag] && !svc.plugins, 'Unexpected Service identity or plugins')
  def policy = readYaml(file:'governance/prohibited-config.yaml')
  def naming = readYaml(file:'governance/naming-rules.yaml')
  def operations = []
  for (route in svc.routes) {
    requireValue(route.name.startsWith(api+'_') && route.name ==~ naming.route_name && route.tags == [tag] && !route.plugins, 'Invalid scoped Route')
    for (path in route.paths) {
      def canonical = path.startsWith('~') && path.endsWith('$') ? path.substring(1,path.size()-1).replaceAll(/\(\?<[^>]+>\[\^#\?\/\]\+\)/, '{}') : path
      requireValue(canonical ==~ naming.route_path, "Invalid route path: ${path}")
      route.methods.each { operations << "${it} ${canonical}".toString() }
    }
  }
  def expected = openApiOperations(spec)
  requireValue(expected && expected == operations.toSet(), 'OpenAPI and generated Routes differ')
  def rules = readYaml(file:'governance/required-plugins.yaml')
  def plugins = []
  if (!dummy) {
    requireValue(vars.DECK_RATE_POLICY in ['local','redis'] && vars.DECK_RATE_MINUTE instanceof Integer && vars.DECK_RATE_MINUTE > 0, 'Invalid rate limit')
    requireValue(vars.DECK_OIDC_ISSUER?.startsWith('https://') && vars.DECK_REQUIRED_ROLE && vars.DECK_OIDC_AUDIENCE, 'OIDC settings required')
    def names = rules.common + (tier == 'external' ? rules.external : [])
    requireValue(names.containsAll(['openid-connect','rate-limiting','request-size-limiting','correlation-id']), 'Missing baseline plugin')
    for (name in names) {
      def plugin = expand(readYaml(file:"components/plugins/${name}.yaml"),vars + [DECK_OPENAPI_SPEC:original])
      requireValue(plugin.name == name && plugin.enabled != false && !plugin.consumer && !plugin.route, 'Invalid baseline plugin')
      if (name == 'rate-limiting' && vars.DECK_RATE_POLICY == 'redis') {
        requireValue(vars.DECK_REDIS_HOST && vars.DECK_REDIS_PORT in 1..65535 && vars.DECK_REDIS_PASSWORD_REF ==~ /\{vault:\/\/.+\}/, 'Redis requires a Vault reference and host/port')
        plugin.config.redis = [host:vars.DECK_REDIS_HOST,port:vars.DECK_REDIS_PORT,password:vars.DECK_REDIS_PASSWORD_REF,ssl:true,ssl_verify:true]
      }
      plugins << plugin
    }
  }
  def values = [host:vars.DECK_BACKEND_HOST, port:vars.DECK_BACKEND_PORT, plugins:[]]
  if (dummy) values.enabled = true
  writeYaml(file:"${dirName}/environment.patch.yaml",data:[
    _format_version:'1.0', patches:[
      [selectors:['$.services[*]'],values:values],
      [selectors:['$'],values:[upstreams:[],_info:[select_tags:[tag]]]]
    ]])
  writeYaml(file:"${dirName}/plugins.yaml",data:[
    _format_version:'1.0', 'add-plugins':plugins ? [[selectors:['$.services[*]'],plugins:plugins]] : []])
  sh "bash scripts/dev.sh build ${api}"
  def built = readYaml(file:"${dirName}/state.yaml")
  def service = built.services[0]
  requireValue(built._info.select_tags == [tag] && service.tags == [tag] &&
    service.routes.every { it.tags == [tag] && it.protocols == ['https'] } &&
    (service.plugins ?: []).every { it.tags == [tag] }, 'Invalid deployment scope or Route protocol')
  requireValue(policy.service_required_settings.every { key,value -> service[key] == value }, 'Invalid upstream TLS settings')
  enforcePolicy(service, policy, tier, dummy)
}

def openApiOperations(spec) {
  def expected = []
  spec.paths.each { path, item ->
    if (path.startsWith('/')) {
      def refs = []
      while (item['$ref']) {
        def ref = item['$ref']
        requireValue(!refs.contains(ref), 'Circular path reference')
        refs << ref
        item = ref.substring(2).split('/').inject(spec) { obj, key -> obj[key.replace('~1','/').replace('~0','~')] }
      }
      item.keySet().findAll { it in ['get','put','post','delete','patch','head','options','trace'] }.each {
        expected << "${it.toUpperCase()} ${path.replaceAll(/\{[^}]+\}/,'{}')}".toString()
      }
    }
  }
  return expected.toSet()
}

def checkSecrets(value, fields) {
  if (value instanceof Map) value.each { k,v ->
    if (k in fields) {
      def values = v instanceof List ? v : [v]
      requireValue(values.every { it instanceof String && it ==~ /\{vault:\/\/.+\}/ }, 'Secret fields require Vault references')
    }
    checkSecrets(v,fields)
  }
  if (value instanceof List) value.each { checkSecrets(it,fields) }
}

def enforcePolicy(service, policy, tier, dummy) {
  requireValue(['connect_timeout','read_timeout','write_timeout'].every { service[it] instanceof Integer && service[it] in 1..600000 } &&
    service.retries instanceof Integer && service.retries in 0..5, 'Invalid timeout or retry settings')
  checkSecrets(service,policy.vault_only_fields)
  if (dummy) {
    requireValue(service.enabled == true && !service.plugins, 'Dummy service must be enabled without plugins')
    return
  }
  def plugins = service.plugins.collectEntries { [(it.name):it.config] }
  requireValue(plugins.size() == service.plugins.size(), 'Duplicate plugin')
  requireValue(service.plugins.every { !it.containsKey('consumer') && !it.containsKey('consumer_group') && !it.containsKey('route') &&
    !it.containsKey('service') && (!it.protocols || 'https' in it.protocols) }, 'Invalid plugin scope')
  def auth = plugins['openid-connect']
  requireValue(auth.auth_methods==['bearer'] && !auth.anonymous && auth.ssl_verify==true &&
    auth.issuer ==~ /https:\/\/[^\s@?#]+/ && auth.audience_required && (auth.roles_required || auth.scopes_required), 'Invalid authentication or authorization')
  def rate = plugins['rate-limiting']
  requireValue(rate.limit_by=='service' && rate.minute instanceof Integer && rate.minute in 1..10000000 &&
    rate.policy in ['redis','local'] && (rate.policy=='redis' || !rate.containsKey('redis')), 'Invalid service rate limit')
  def size = plugins['request-size-limiting']
  requireValue(size.size_unit=='megabytes' && size.allowed_payload_size in 1..100, 'Invalid request size policy')
  if (tier=='external') {
    def allow = plugins['ip-restriction']?.allow
    requireValue(plugins['oas-validation'] && allow instanceof List && allow &&
      allow.every { it instanceof String && !it.endsWith('/0') }, 'External API requires schema validation and restricted networks')
  }
}

return this
