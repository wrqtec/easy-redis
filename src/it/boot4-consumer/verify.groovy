def log = new File(basedir, 'build.log')
assert log.isFile()
assert log.contains('BUILD SUCCESS')
def tree = new File(basedir, 'target/dependency-tree.txt')
assert tree.isFile()
def text = tree.getText('UTF-8')
def pom = new XmlParser().parse(new File(basedir, 'pom.xml'))
def bom = pom.dependencyManagement.dependencies.dependency.find {
    it.artifactId.text() == 'easy-redis-bom'
}
def groupId = bom.groupId.text()
assert text.contains("${groupId}:easy-redis-autoconfigure-boot4:jar:")
assert text.contains('org.springframework.boot:spring-boot:jar:4.2.0:')
assert text.contains('org.springframework:spring-core:jar:7.1.0:')
assert text.contains('io.lettuce:lettuce-core:jar:7.8.0.RELEASE:')
assert text.contains('io.netty:netty-common:jar:4.2.20.Final:')
assert text.contains('com.fasterxml.jackson.core:jackson-databind:jar:2.21.8:')
assert text.contains('tools.jackson.core:jackson-databind:jar:3.1.8:')
['easy-redis-autoconfigure-boot2', 'easy-redis-spring-boot2-starter',
 'easy-redis-autoconfigure-boot3', 'easy-redis-spring-boot3-starter'].each {
    assert !text.contains(it): "Boot 2/3 dependency leaked: ${it}"
}
assert !text.contains('org.springframework.boot:spring-boot:jar:2.')
assert !text.contains('org.springframework.boot:spring-boot:jar:3.')
def aotDirectory = new File(basedir, 'target/aot-verification')
assert aotDirectory.isDirectory()
def aotLogs = []
aotDirectory.eachFileRecurse { if (it.name == 'aot-runtime.log') aotLogs << it }
assert !aotLogs.isEmpty()
assert aotLogs.every { it.length() > 0 }
def reports = new File(basedir, 'target/surefire-reports').listFiles()
assert reports != null
def testReports = reports.findAll { it.name.endsWith('.txt') }
assert !testReports.isEmpty()
assert testReports.every { it.length() > 0 }
return true
