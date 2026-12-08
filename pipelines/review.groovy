def report(path, retirement = false, previewOnly = false) {
  def plan = readJSON(file:path, returnPojo:true)
  def counts = plan.summary
  def actions = ['creating','updating','deleting']
  def expectedCounts = (actions + ['total']).toSet()
  if (plan.errors || !(counts instanceof Map) || counts.keySet() != expectedCounts ||
      !(plan.changes instanceof Map) || plan.changes.keySet() != actions.toSet()) {
    error('Invalid decK diff')
  }
  def countsMatch = actions.every { action ->
    def entries = plan.changes[action]
    entries instanceof List && counts[action] instanceof Integer && counts[action] == entries.size()
  }
  if (!countsMatch || counts.total != counts.creating + counts.updating + counts.deleting) {
    error('Invalid decK diff')
  }
  if (counts.deleting && !retirement && !previewOnly) error('DEV deletions are blocked during normal deployment')
  if (retirement) {
    def allowed = [service:[retirement.api], route:retirement.routes]
    if (counts.creating || counts.updating || !plan.changes.deleting.every { change ->
      def old = change.body?.old
      allowed[change.kind]?.contains(change.name) && old?.name == change.name &&
        old.tags?.contains('owner-' + retirement.api) &&
        (change.kind != 'service' || old.host == retirement.backend_host)
    }) error('Retirement can only remove the approved demo Service and Routes')
  }
  return plan
}

def redact(value) {
  if (value instanceof Map) return value.collectEntries { k,v ->
    [(k): (k ==~ /(?i).*(secret|password|token|private.?key|authorization|cookie|headers|certificate).*/ ? '[REDACTED]' : redact(v))]
  }
  if (value instanceof List) return value.collect { redact(it) }
  return value
}

// Match transient IDs of newly created entities only. Retain existing IDs and all configuration.
def comparable(plan) {
  def ids = [:]
  plan.changes.creating.each { change ->
    def entity = change.body?.new
    if (entity?.id && entity.name && change.kind in ['service','route','plugin']) ids[entity.id] = "${change.kind}:${entity.name}".toString()
  }
  def changes = [:]
  plan.changes.each { action, entries ->
    def indexed = [:]
    entries.each { change ->
      def entity = change.body?.new
      if (action == 'creating' && entity?.id && ids[entity.id]) entity.id = ids[entity.id]
      for (key in ['service','route']) {
        def ref = entity?.get(key)
        if (ref instanceof Map && ids[ref.id]) ref.id = ids[ref.id]
      }
      if (change.kind == 'plugin' && change.name) ids.each { id, label -> change.name = change.name.replace(id,label) }
      def key = [change.kind,change.name]
      if (indexed.containsKey(key)) error('Ambiguous diff identity')
      indexed[key] = change
    }
    changes[action] = indexed
  }
  return plan + [changes:changes]
}
def selectApis(scope, request, inventory) {
  def enabled = inventory.apis
  if (scope == 'ALL_ENABLED') {
    if (request.trim()) error('Leave SELECTION blank for ALL_ENABLED')
    return enabled.toList().sort()
  }
  if (!(scope in ['API','DOMAIN'])) error('Unknown deployment scope')
  def selected = request.split(',', -1).collect { it.trim() }.unique()
  def available = scope == 'API' ? enabled : enabled.collect { inventory.domains[it] }
  def unavailable = selected - available
  if (unavailable) error("Unknown or disabled DEV selection: ${unavailable.join(', ')}")
  return (scope == 'API' ? selected : enabled.findAll { selected.contains(inventory.domains[it]) }).sort()
}

def batchSummary(plans, buildUrl) {
  def changed = plans.findAll { api, plan -> plan.summary.total }
  def counts = ['creating','updating','deleting'].collect { action ->
    plans.values().collect { it.summary[action] }.sum() ?: 0
  }
  def lines = ["${changed.size()} APIs with changes | ${plans.size() - changed.size()} unchanged",
    "${counts[0]} creates | ${counts[1]} updates | ${counts[2]} deletes"]
  def deleting = changed.keySet().findAll { changed[it].summary.deleting }
  def ordered = deleting.toList() + (changed.keySet() - deleting).toList()
  for (api in ordered) {
    def plan = changed[api]
    lines << "\n${api.toUpperCase()}"
    ['deleting':'- DELETE','creating':'+ CREATE','updating':'~ UPDATE'].each { action, label ->
      plan.changes[action].each { change ->
        def before = change.body?.old ?: [:]
        def after = change.body?.new ?: [:]
        def detail = ''
        if (change.kind == 'route' && after.methods && after.paths) {
          detail = " | ${after.methods.join(', ')} ${after.paths.join(', ')}"
        }
        if (change.kind == 'service' && after.host) detail = " | backend ${after.host}:${after.port}"
        lines << "  ${label} ${change.kind} ${change.name}${detail}"
        if (action == 'updating') {
          (before.keySet() + after.keySet()).unique().sort().each { field ->
            if (before[field] != after[field]) {
              if (field == 'config') {
                def oldConfig = before.config instanceof Map ? before.config : [:]
                def newConfig = after.config instanceof Map ? after.config : [:]
                def keys = (oldConfig.keySet() + newConfig.keySet()).unique().findAll { oldConfig[it] != newConfig[it] }
                lines << "    config fields changed: ${keys.sort().join(', ')} (see full diff)"
              } else {
                lines << "    ${field}: ${before[field]} → ${after[field]}"
              }
            }
          }
        }
      }
    }
    if ((plan.changes.creating + plan.changes.updating).any { it.body?.new.toString() =~ /(?i)(replace[_-]|\.invalid\b|change_me|your_)/ }) {
      lines << '  CHECK Sample values in proposed configuration'
    }
    lines << "  Details: ${buildUrl}artifact/build/${api}/review.json"
  }
  return lines.join('\n')
}

def colorSummary(summary) {
  return summary.readLines().collect { line ->
    def color = ''
    if (line.startsWith('  + CREATE ')) color = '32'
    if (line.startsWith('  ~ UPDATE ')) color = '33'
    if (line.startsWith('  - DELETE ')) color = '31'
    if (line.startsWith('  CHECK ')) color = '1;33'
    if (line ==~ /[A-Z][A-Z0-9-]{2,62}/) color = '1;36'
    color ? "\u001B[${color}m${line}\u001B[0m".toString() : line
  }.join('\n')
}

return this
