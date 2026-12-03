"""Immutable tagged packages and successful deployment receipts on trusted shared storage."""
import argparse
import json
import os
from pathlib import Path
import shutil
import tempfile

from release import PREDECESSOR, TAG, check_receipt, sha
from validate import identifier


def publish(root, package):
    manifest = json.loads((package / 'manifest.json').read_text())
    tag, api = manifest['tag'], identifier(manifest['api'])
    if not TAG.fullmatch(tag):
        raise ValueError('Expected signed release package')
    parent = root / 'packages' / tag
    parent.mkdir(parents=True, exist_ok=True)
    destination = parent / api
    # Caller holds the release registry lock. Publish all bytes together.
    if destination.exists():
        if sha(destination / 'manifest.json') != sha(package / 'manifest.json'):
            raise ValueError('Release package already bound to different content')
        return
    with tempfile.TemporaryDirectory(dir=parent) as tmp:
        staged = Path(tmp) / 'package'
        shutil.copytree(package, staged)
        staged.rename(destination)


def receipt_path(root, manifest, env):
    identity = manifest['commit'] if env == 'dev' else manifest['tag']
    return root / 'receipts' / env / identifier(manifest['api']) / (identity + '.json')


def receipt(root, package, env, source=None):
    manifest = json.loads((package / 'manifest.json').read_text())
    if source is None:
        previous = receipt_path(root, manifest, PREDECESSOR[env])
        if not previous.is_file():
            raise ValueError(f'Missing successful {PREDECESSOR[env]} deployment for this API and release')
        check_receipt(manifest, env, json.loads(previous.read_text()), 'DEPLOY', package)
        return
    data = json.loads(source.read_text())
    check_receipt(manifest, env, data, 'ROLLBACK', package)
    destination = receipt_path(root, manifest, env)
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=destination.parent, delete=False) as stream:
        tmp = Path(stream.name)
        try:
            stream.write(source.read_bytes())
            stream.flush()
            os.fsync(stream.fileno())
        except BaseException:
            tmp.unlink(missing_ok=True)
            raise
    try:
        os.replace(tmp, destination)
    finally:
        tmp.unlink(missing_ok=True)


def check_inventory(root, inventory):
    """Block accidental removal of APIs with recorded deployments."""
    known = {p.name for p in (root/'receipts').glob('*/*') if p.is_dir() and any(p.glob('*.json'))}
    missing = sorted(known - set(inventory))
    if missing:
        raise ValueError('Missing deployed API folders; review retirement or rename: ' + ', '.join(missing))
    disabled = sorted(api for api, enabled in inventory.items()
                      if not enabled and any((root/'receipts'/'dev'/api).glob('*.json')))
    if disabled:
        raise ValueError('Previously deployed DEV APIs disabled; review retirement: ' + ', '.join(disabled))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['publish','choices','check','record','inventory'])
    parser.add_argument('registry', type=Path)
    parser.add_argument('package', type=Path, nargs='?')
    parser.add_argument('environment', choices=['dev', *PREDECESSOR], nargs='?')
    parser.add_argument('receipt', type=Path, nargs='?')
    args = parser.parse_args()
    if not args.registry.is_dir() or args.registry.is_symlink():
        parser.error('Provision the trusted shared registry directory first')
    if args.action == 'choices':
        packages = [(p.parent.name, p.name) for p in (args.registry/'packages').glob('*/*')
                    if TAG.fullmatch(p.parent.name) and (p/'manifest.json').is_file()]
        print(json.dumps(dict(apis=sorted({api for _,api in packages}),
                              tags=sorted({tag for tag,_ in packages}))))
    elif args.action == 'inventory':
        check_inventory(args.registry, json.loads(args.package.read_text()))
    elif args.action == 'publish':
        publish(args.registry, args.package)
    else:
        receipt(args.registry, args.package, args.environment, args.receipt)


if __name__ == '__main__':
    main()
