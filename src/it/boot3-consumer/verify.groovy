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
assert text.contains("${groupId}:easy-redis-autoconfigure-boot3:jar:")
assert !text.contains('easy-redis-autoconfigure-boot2')
assert !text.contains('easy-redis-spring-boot2-starter')
assert !text.contains('org.springframework:spring-web:jar:')
assert !text.contains('org.springframework:spring-webmvc:jar:')
assert !text.contains('org.springframework.security:spring-security-')
return true
