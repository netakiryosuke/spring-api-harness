def process = new ProcessBuilder("git", "init", "-q").directory(basedir).inheritIO().start()
assert process.waitFor() == 0
return true
