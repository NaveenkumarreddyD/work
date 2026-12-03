"""Give an exact copy of a tested DEV package its verified signed Git tag."""
import json
from pathlib import Path
import subprocess
import sys

from release import TAG, check_identity


def stamp(package, tag, commit):
    if not TAG.fullmatch(tag):
        raise ValueError('Invalid release tag')
    check_identity(package, 'dev-' + commit, commit, commit)
    ref = 'refs/tags/' + tag
    subprocess.run(['git', 'verify-tag', ref], check=True)
    def resolve(revision):
        return subprocess.check_output(['git', 'rev-parse', revision], text=True).strip()
    if resolve(ref + '^{commit}') != commit:
        raise ValueError('Release tag differs from the deployed DEV commit')
    path = package / 'manifest.json'
    manifest = json.loads(path.read_text())
    manifest.update(tag=tag, tag_object=resolve(ref))
    path.write_text(json.dumps(manifest,sort_keys=True,indent=2)+'\n')


if __name__ == '__main__':
    stamp(Path(sys.argv[1]), *sys.argv[2:])
