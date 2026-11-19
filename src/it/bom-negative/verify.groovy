def log = new File(basedir, 'build.log')
assert log.isFile()
def text = log.getText('UTF-8')
assert text.contains('dependencies.dependency.version')
assert text.contains('io.lettuce:lettuce-core:jar is missing')
def pom = new XmlParser().parse(new File(basedir, 'pom.xml'))
def groupId = pom.dependencyManagement.dependencies.dependency.find {
    it.artifactId.text() == 'easy-redis-bom'
}.groupId.text()
assert !text.contains("Could not find artifact ${groupId}:easy-redis-bom")
assert !text.contains('Non-resolvable import POM')
return true
