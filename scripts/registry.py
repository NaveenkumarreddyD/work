#!/usr/bin/env python3
"""First-seen immutable reference/package binding on trusted durable storage.

Jenkins must hold the global release-registry lock. This is not a GitLab tag
protection substitute or a cryptographic signature. Restrict registry writes to
trusted jobs and retain it outside ephemeral workspaces.
"""
import json
import os
from pathlib import Path
import re
import sys
import tempfile
from release import sha, TAG
from validate import identifier

def register(registry, package):
    registry=Path(registry);package=Path(package)
    if not registry.is_dir() or registry.is_symlink(): raise ValueError('provision trusted durable registry first')
    m=json.loads((package/'manifest.json').read_text());identifier(m['api'])
    if not (TAG.fullmatch(m['tag']) or re.fullmatch('dev-[a-f0-9]{40}',m['tag'])): raise ValueError('invalid reference')
    for key in ('commit','tag_object'):
        if not re.fullmatch('[a-f0-9]{40}',m[key]): raise ValueError('invalid Git identity')
    # Global tag binding protects even when different APIs first deploy in different builds.
    entries=[(m['tag']+'.json', {'commit':m['commit'],'tag_object':m['tag_object']}),
             (m['tag']+'--'+m['api']+'.json', {'manifest_sha256':sha(package/'manifest.json')})]
    for name, binding in entries:
        path=registry/name
        if path.is_symlink(): raise ValueError('registry symlink rejected')
        data=(json.dumps(binding,sort_keys=True)+'\n').encode()
        # Publish complete bytes atomically so a failed writer cannot poison retries.
        tmp = None
        try:
            with tempfile.NamedTemporaryFile(dir=registry,delete=False) as stream:
                tmp = Path(stream.name)
                stream.write(data)
                stream.flush()
                os.fchmod(stream.fileno(),0o440)
                os.fsync(stream.fileno())
            try:
                os.link(tmp,path)
            except FileExistsError:
                if path.is_symlink() or path.read_bytes()!=data:
                    raise ValueError('immutable release ref/package changed; issue a new tag')
        finally:
            if tmp is not None: tmp.unlink(missing_ok=True)
    print('Immutable reference/package binding verified')

if __name__=='__main__':
    try:
        if len(sys.argv)!=3: raise ValueError('usage: registry.py REGISTRY PACKAGE')
        register(*sys.argv[1:])
    except (ValueError,KeyError,OSError) as e:sys.exit(str(e))
