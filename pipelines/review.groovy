def report(path, retirement = false) {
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
  if (counts.deleting && !retirement) error('DEV deletions are blocked during normal deployment')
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
def textDiff(plan) {
  def lines = []
  ['creating','updating','deleting'].each { action ->
    plan.changes[action].each { change ->
      lines << "${action} ${change.kind} ${change.name} {"
      def before = change.body?.old ?: [:]
      def after = change.body?.new ?: [:]
      (before.keySet() + after.keySet()).unique().sort().each { field ->
        if (before[field] != after[field] || before.containsKey(field) != after.containsKey(field)) {
          if (before.containsKey(field)) lines << "-  ${field}: ${before[field]}"
          if (after.containsKey(field)) lines << "+  ${field}: ${after[field]}"
        }
      }
      lines << '}'
    }
  }
  def counts = plan.summary
  lines.addAll(['', 'Summary:', "  Created: ${counts.creating}", "  Updated: ${counts.updating}", "  Deleted: ${counts.deleting}"])
  return lines.join('\n')
}

return this
