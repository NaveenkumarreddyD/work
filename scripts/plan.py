"""Validate scoped diffs and publish a redacted review copy."""
import json
from copy import deepcopy
from pathlib import Path
import re
import sys

SECRET=re.compile(r'secret|password|token|private.?key|authorization|cookie|headers|certificate',re.I)
def redact(value):
    if isinstance(value,dict):return {k:('[REDACTED]' if SECRET.search(str(k)) else redact(v)) for k,v in value.items()}
    if isinstance(value,list):return [redact(v) for v in value]
    return value

def check_diff(report, allow_deletions):
    if not isinstance(report,dict) or report.get('errors'): raise ValueError('decK diff errors')
    summary=report.get('summary',{})
    if set(summary)!={'creating','updating','deleting','total'} or any(type(v)is not int or v<0 for v in summary.values()): raise ValueError('invalid diff summary')
    if summary['total']!=sum(summary[k] for k in ('creating','updating','deleting')): raise ValueError('invalid diff totals')
    changes=report.get('changes',{})
    if set(changes)!={'creating','updating','deleting'} or any(not isinstance(v,list) for v in changes.values()): raise ValueError('invalid diff changes')
    if any(len(changes[k])!=summary[k] for k in changes): raise ValueError('diff count mismatch')
    if summary['deleting'] and not allow_deletions: raise ValueError('deletion requires explicit authorization and snapshot')
    return summary

def comparable_plan(report):
    """Resolve transient create IDs only in decK entity identity and relationship fields."""
    check_diff(report, allow_deletions=True)
    plan = deepcopy(report)
    changes = plan['changes']
    created = {}
    for change in changes['creating']:
        kind = change['kind']
        entity = change.get('body', {}).get('new') or {}
        if kind in ('service', 'route', 'plugin') and entity.get('id') and entity.get('name'):
            # The current repository supports one instance of each plugin per Service.
            created[entity['id']] = (kind, entity['name'])
    for action, entries in changes.items():
        for change in entries:
            entity = change.get('body', {}).get('new') or {}
            if action == 'creating' and entity.get('id') in created:
                entity['id'] = created[entity['id']]
            for kind in ('service', 'route'):
                ref = entity.get(kind)
                if isinstance(ref, dict) and ref.get('id') in created:
                    ref['id'] = created[ref['id']]
            # decK can include the parent ID in a plugin's display label.
            if change['kind'] == 'plugin' and isinstance(change.get('name'), str):
                for uid, (kind, name) in created.items():
                    if kind in ('service', 'route'):
                        change['name'] = change['name'].replace(uid, f'<{kind}:{name}>')
        entries.sort(key=lambda entry: json.dumps(entry, sort_keys=True))
    return json.dumps(plan, sort_keys=True)

def compare_plans(approved,current):
    if comparable_plan(approved) != comparable_plan(current):
        raise ValueError('plan changed since approval; review and approve a new plan')


def main():
    files = [Path(p) for p in sys.argv[1:]]
    approved = json.loads(files[0].read_text())
    summary = check_diff(approved, allow_deletions=False)
    if len(files) == 1:
        files[0].with_name('review.json').write_text(json.dumps(redact(approved), indent=2))
    elif sys.argv[2] != "--count":
        compare_plans(approved, json.loads(files[1].read_text()))
    print(summary['total'])


if __name__ == '__main__':
    main()
