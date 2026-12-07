def report(path) {
  def plan = readJSON(file:path, returnPojo:true)
  def counts = plan.summary
  def actions = ['creating','updating','deleting']
  if (plan.errors || counts?.keySet()?.toList()?.sort() != (actions + ['total']).sort() ||
      !(plan.changes instanceof Map) || plan.changes.keySet().toSet() != actions.toSet() ||
      !actions.every { plan.changes[it] instanceof List && counts[it] instanceof Integer && counts[it] == plan.changes[it].size() } ||
      counts.total != counts.creating + counts.updating + counts.deleting) error('Invalid decK diff')
  if (counts.deleting) error('DEV deletions are blocked')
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
def summary(plan) {
  def counts = plan.summary
  def lines = ["Create ${counts.creating} | Update ${counts.updating} | Delete ${counts.deleting}"]
  ['creating':'CREATE', 'updating':'UPDATE', 'deleting':'DELETE'].each { action, label ->
    plan.changes[action].each { change ->
      def before = change.body?.old ?: [:]
      def after = change.body?.new ?: [:]
      def entity = after ?: before
      def detail = ''
      if (change.kind == 'route' && entity.methods && entity.paths) {
        detail = " | ${entity.methods.join(', ')} ${entity.paths.join(', ')}"
      }
      if (change.kind == 'service' && entity.enabled == false) detail = ' (disabled for traffic)'
      lines << "${label} ${change.kind} ${change.name}${detail}"
      if (action == 'updating') {
        (before.keySet() + after.keySet()).unique().sort().each { field ->
          if (before[field] != after[field]) {
            lines << "  ${field}: ${before[field]} → ${after[field]}"
          }
        }
      }
    }
  }
  return lines.join('\n')
}

return this
