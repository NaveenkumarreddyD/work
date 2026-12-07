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
binding.findFiles = { args -> def files = []; new File('apis').eachFileRecurse { if (it.name=='metadata.yaml') files << [path:it.path] }; files }
binding.sh = { cmd -> def p = ['bash','-c',cmd].execute(); p.consumeProcessOutput(System.out,System.err); assert p.waitFor()==0 }
binding.error = { message -> throw new IllegalStateException(message) }
def renderer = shell.parse(new File('pipelines/render.groovy'))
assert renderer.buildAll() == ['billing-payments']
def state = read('build/billing-payments/state.yaml')
def payments = state.services.first()
assert !payments.enabled && payments.host=='payments-demo.invalid' && payments.port==443
assert payments.plugins==[] && payments.routes.size()==2
assert state._info.select_tags==['owner-billing-payments']
assert payments.routes.every { it.methods==['GET'] && it.tags==['owner-billing-payments'] }
assert read('build/customer-profiles/state.yaml').services.first().plugins.size()==4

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
report.changes.deleting << report.changes.creating.remove(0)
report.summary.creating=0
report.summary.deleting=1
try { review.report('plan'); assert false } catch (IllegalStateException expected) { assert expected.message.contains('deletions') }
shell.parse(new File('Jenkinsfile'))
println 'DEV configuration, scope, plan comparison, deletion and redaction checks passed.'
