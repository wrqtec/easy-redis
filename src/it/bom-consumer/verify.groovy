def tree = new File(basedir, 'target/dependency-tree.txt')
assert tree.isFile()
def text = tree.getText('UTF-8')
def pom = new XmlParser().parse(new File(basedir, 'pom.xml'))
def bom = pom.dependencyManagement.dependencies.dependency.find {
    it.artifactId.text() == 'easy-redis-bom'
}
assert bom != null
def groupId = bom.groupId.text()
def version = bom.version.text()
assert groupId && version
assert text.contains("${groupId}:easy-redis-core:jar:${version}:compile")
assert text.contains('io.lettuce:lettuce-core:jar:6.1.10.RELEASE:compile')
return true
