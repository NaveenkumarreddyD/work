// Run from a clean checkout with Groovy, SnakeYAML and the pinned decK on PATH.
import org.yaml.snakeyaml.Yaml
import groovy.json.JsonSlurperClassic
def yaml = new Yaml()
def shell = new GroovyShell(binding)
def read = { String path -> yaml.load(new File(path).text) }
binding.readYaml = { args -> read(args.file) }
binding.writeYaml = { args ->
  def text = yaml.dump(args.data)
  if (args.returnText) return text
  def file = new File(args.file)
  file.parentFile.mkdirs()
  file.text = text
}
binding.findFiles = { args ->
  def matcher = java.nio.file.FileSystems.default.getPathMatcher('glob:' + args.glob)
  def files = []
  new File(args.glob.tokenize('/').first()).eachFileRecurse { if (matcher.matches(it.toPath())) files << [path:it.path] }
  files
}
binding.sh = { cmd -> def p = ['bash','-c',cmd].execute(); p.consumeProcessOutput(System.out,System.err); assert p.waitFor()==0 }
binding.error = { message -> throw new IllegalStateException(message) }
def renderer = shell.parse(new File('pipelines/dev.groovy'))
def target = renderer.devTarget()
assert target.credential_id == 'konnect-cicd-dev-token'
assert "kong-${target.konnect_addr}-${target.control_plane}".replaceAll(/[^A-Za-z0-9_.-]/,'-') == 'kong-https---us.api.konghq.com-spire-dev'
assert renderer.buildAll(target) == [apis:['maximo-payments'], domains:['maximo-payments':'maximo'], retirement:false]
def state = read('build/maximo-payments/state.yaml')
def payments = state.services.first()
assert payments.enabled == true && payments.host=='payments-demo.invalid' && payments.port==443
assert payments.plugins==[] && payments.routes.size()==2
assert state._info.select_tags==['owner-maximo-payments']
assert payments.routes.every { it.methods==['GET'] && it.tags==['owner-maximo-payments'] }
assert payments.routes*.name.toSet() == ["maximo-payments_listpayments", "maximo-payments_getpaymentbyid"].toSet()
assert payments.name == "maximo-payments" && payments.tags == ["owner-maximo-payments"]
assert payments.routes.every { it.name.startsWith("maximo-payments_") && it.paths.every { path -> path.startsWith("~/maximo/payments/v1") } }
def profiles = read("build/ccb-profiles/state.yaml").services.first()
assert profiles.name == "ccb-profiles" && profiles.tags == ["owner-ccb-profiles"] && profiles.plugins.size()==4
assert profiles.routes*.name == ["ccb-profiles_listprofiles"]
assert profiles.routes.every { it.name.startsWith("ccb-profiles_") && it.paths.every { path -> path.startsWith("~/ccb/profiles/v1") } }

def review = shell.parse(new File('pipelines/review.groovy'))
def sample = { id,host ->
  [summary:[creating:1,updating:0,deleting:0,total:1],changes:[creating:[[kind:'service',name:'payments',body:[new:[name:'payments',id:id,host:host]]]],updating:[],deleting:[]]]
}
assert review.comparable(sample('a','host')) == review.comparable(sample('b','host'))
assert review.comparable(sample('a','host')) != review.comparable(sample('b','changed'))
assert review.redact([config:[password:'hidden']]) == [config:[password:'[REDACTED]']]
def report = sample('a','host')
binding.readJSON = { args -> report }
assert review.report('plan').summary.total == 1
report.changes.unexpected = []
try { review.report('plan'); assert false } catch (IllegalStateException expected) { assert expected.message.contains('Invalid') }
report.changes.remove('unexpected')
report.changes.deleting << report.changes.creating.remove(0)
report.summary.creating=0
report.summary.deleting=1
assert review.report('drift', false, true).summary.deleting == 1
try { review.report('plan'); assert false } catch (IllegalStateException expected) { assert expected.message.contains('deletions') }
shell.parse(new File('Jenkinsfile'))
println 'DEV configuration, scope, plan comparison, deletion and redaction checks passed.'

def preview = sample('payment-id', 'payments-demo.invalid')
preview.changes.creating[0].body.new.enabled = false
assert review.batchSummary(['maximo-payments':preview], '/build/').contains('MAXIMO-PAYMENTS')
def update = [summary:[creating:0,updating:1,deleting:0,total:1],changes:[creating:[],deleting:[],
  updating:[[kind:'service',name:'maximo-payments',body:[
    old:[host:'before.example',password:'old-value'],new:[host:'after.example',password:'new-value']]]]]]
def summary = review.batchSummary(['maximo-payments':review.redact(update), 'ccb-profiles':preview], '/build/')
assert summary.contains('host: before.example → after.example')
assert summary.contains('CCB-PROFILES') && summary.contains('1 creates | 1 updates | 0 deletes')
assert summary.contains('CHECK Sample values')
def inventory = [apis:['maximo-payments','ccb-profiles','maximo-work-orders'],
  domains:['maximo-payments':'maximo','ccb-profiles':'ccb','maximo-work-orders':'maximo']]
assert review.selectApis('API', 'ccb-profiles, maximo-payments, ccb-profiles', inventory) == ['ccb-profiles','maximo-payments']
assert review.selectApis('DOMAIN', 'maximo', inventory) == ['maximo-payments','maximo-work-orders']
assert review.selectApis('ALL_ENABLED', '', inventory) == ['ccb-profiles','maximo-payments','maximo-work-orders']
assert !summary.contains('old-value') && !summary.contains('new-value')

def retirement = read("governance/retirement-policy.yaml").dev.apis["maximo-payments"] + [api:"maximo-payments"]
def dummy = [name:'maximo-payments', enabled:false, host:'payments-demo.invalid', tags:['owner-maximo-payments']]
report = [summary:[creating:0,updating:0,deleting:1,total:1], changes:[creating:[],updating:[],
  deleting:[[kind:'service',name:dummy.name,body:[old:dummy]]]]]
assert review.report('retirement', retirement).summary.deleting == 1
dummy.enabled = true
assert review.report('retirement', retirement).summary.deleting == 1
dummy.host = 'real.example'
try {
  review.report('retirement', retirement)
  assert false
} catch (IllegalStateException expected) {
  assert expected.message.contains('approved demo')
}

def originalReadYaml = binding.readYaml
binding.readYaml = { args ->
  def document = originalReadYaml(args)
  if (args.file == 'environments/nonprod/dev/apis/maximo/payments.yaml') document.retire = true
  document
}
assert renderer.buildAll(target) == [apis:['maximo-payments'], domains:['maximo-payments':'maximo'], retirement:retirement]
def retirementState = read('build/maximo-payments/state.yaml')
assert retirementState.services == []
assert retirementState._info.select_tags == ['owner-maximo-payments']

def colored = review.colorSummary('CCB-PROFILES\n  + CREATE service\n  ~ UPDATE route\n  - DELETE plugin\n  CHECK Sample values')
assert colored.readLines() == [
  '\u001B[1;36mCCB-PROFILES\u001B[0m',
  '\u001B[32m  + CREATE service\u001B[0m',
  '\u001B[33m  ~ UPDATE route\u001B[0m',
  '\u001B[31m  - DELETE plugin\u001B[0m',
  '\u001B[1;33m  CHECK Sample values\u001B[0m'
]
