"""Generate one domain-qualified gateway state from the reviewed contract."""
import argparse
import os
import re
import subprocess
import tempfile
from pathlib import Path

import yaml

from validate import ENVS, ROOT, inventory, api_directory, contract, load, settings, validate_openapi, validate_state


def expand(value, variables):
    if isinstance(value, dict):
        return {k: expand(v, variables) for k, v in value.items()}
    if isinstance(value, list):
        return [expand(v, variables) for v in value]
    if isinstance(value, str):
        match = re.fullmatch(r'\$\{\{ env "(\w+)" \}\}', value)
        if match:
            return variables[match[1]]
    return value


def build(api, env, output):
    folder = api_directory(ROOT, api)
    meta, target, overlay = settings(ROOT, api, env)
    spec = load(folder/'openapi.yaml')
    validate_openapi(spec)
    tag = 'owner-' + api
    deck = ['deck', '--config', str(ROOT/'pipelines/deck.yaml')]
    with tempfile.TemporaryDirectory() as directory:
        source = Path(directory)/'openapi.yaml'
        source.write_text(yaml.safe_dump(dict(spec, **{'x-kong-name':api}), sort_keys=False))
        generated = Path(directory)/'generated.yaml'
        subprocess.run(deck + ['file','openapi2kong','--uuid-base',api,'--select-tag',tag,
                               '-s',str(source),'-o',str(generated)],check=True)
        state = load(generated)
    if state.pop('upstreams', []) or len(state['services']) != 1:
        raise ValueError('Each API must generate one Service and use its environment backend')
    svc, = state['services']
    if svc['name'] != api or svc.get('plugins'):
        raise ValueError('Service identity and policy belong to the build')
    variables = dict(overlay['variables'], DECK_OPENAPI_SPEC=yaml.safe_dump(spec,sort_keys=False))
    components = ROOT/'components'
    svc.update(expand(load(components/'services/default.yaml'), variables))
    for route in svc['routes']:
        if not route['name'].startswith(api+'_'): raise ValueError('route identity outside API namespace')
        route.update(load(components/'routes/default.yaml'))
    rules = load(ROOT/'governance/required-plugins.yaml')
    svc['plugins'] = []
    names = rules['common'] + (rules['external'] if meta['tier']=='external' else [])
    if overlay.get('mode') == 'configuration-only':
        svc['enabled'] = False
        names = []
    for name in names:
        plugin = expand(load(components/'plugins'/f'{name}.yaml'), variables)
        plugin['tags'] = [tag]
        if name=='rate-limiting' and variables['DECK_RATE_POLICY']=='redis':
            plugin['config']['redis'] = dict(host=variables['DECK_REDIS_HOST'], port=variables['DECK_REDIS_PORT'],
                                             password=variables['DECK_REDIS_PASSWORD_REF'],ssl=True,ssl_verify=True)
        svc['plugins'].append(plugin)
    state['_info'] = {'select_tags':[tag]}
    draft = not (target['enabled'] and overlay['enabled'])
    # Validate structural policy even while example values await environment onboarding.
    validate_state(state,api,meta['tier'],env,draft=draft)
    contract(state,spec)
    output.mkdir(parents=True,exist_ok=True)
    path = output/'state.yaml'
    path.write_text(yaml.safe_dump(state, sort_keys=False))
    subprocess.run(deck+['file','validate',str(path)],check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    commands.add_parser('validate')
    render = commands.add_parser('render')
    render.add_argument('api')
    render.add_argument('environment', choices=ENVS)
    render.add_argument('output', type=Path)
    package = commands.add_parser('package')
    package.add_argument('ref')
    package.add_argument('api')
    package.add_argument('output', type=Path)
    args = parser.parse_args()

    if args.command == 'render':
        build(args.api, args.environment, args.output)
    elif args.command == 'validate':
        apis = list(inventory())
        if not apis:
            parser.error('No APIs found')
        for api in apis:
            for environment in ENVS:
                build(api, environment, ROOT/'build/check'/environment/api)
    else:
        from release import make_manifest
        os.umask(0o077)
        api_directory(ROOT, args.api)
        args.output.mkdir(parents=True, exist_ok=False)
        for environment in ENVS:
            build(args.api, environment, args.output/environment)
        make_manifest(ROOT, args.output, args.api, args.ref)


if __name__ == '__main__':
    main()
