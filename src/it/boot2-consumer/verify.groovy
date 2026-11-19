def log = new File(basedir, 'build.log')
assert log.isFile()
assert log.contains('BUILD SUCCESS')
return true
