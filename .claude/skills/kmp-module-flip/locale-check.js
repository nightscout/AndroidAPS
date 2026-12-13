// Checks the values-xx files around a module move. Run it from the repo root. It reads the working
// tree and changes nothing.
//
//   node .claude/skills/kmp-module-flip/locale-check.js before pump/insight
//   node .claude/skills/kmp-module-flip/locale-check.js after origin/dev
const { execFileSync } = require('child_process')
const fs = require('fs')

const [mode, arg] = process.argv.slice(2)
if (!['before', 'after'].includes(mode) || !arg) {
  console.error('Use: before <module folder>, or after <the branch that was merged>')
  process.exit(2)
}

const git = (args, input) => execFileSync('git', args, { encoding: 'utf8', input, maxBuffer: 1 << 28 })
const lines = text => text.split('\n').filter(Boolean)
const LOCALE_FILE = /^(.+)\/src\/(?:main|androidMain)\/res\/values-([^/]+)\/([^/]+\.xml)$/

// Map of "module file.xml" -> Map of locale -> content hash. `entries` is a list of [path, hash].
function byFile(entries) {
  const files = new Map()
  for (const [path, hash] of entries) {
    const match = LOCALE_FILE.exec(path)
    if (!match) continue
    const key = `${match[1]} ${match[3]}`
    if (!files.has(key)) files.set(key, new Map())
    files.get(key).set(match[2], hash)
  }
  return files
}

const paths = [...new Set(lines(git(['ls-files', '-co', '--exclude-standard'])))].filter(p => fs.existsSync(p))
const localePaths = paths.filter(p => LOCALE_FILE.test(p))
const hashes = lines(git(['hash-object', '--stdin-paths'], localePaths.join('\n') + '\n'))
const here = byFile(localePaths.map((p, i) => [p, hashes[i]]))
let problems = 0
const report = text => { problems++; console.log(text) }

if (mode === 'before') {
  const module = arg.replace(/\/$/, '')
  for (const [file, locales] of here) {
    if (!file.startsWith(`${module} `)) continue
    const same = new Map()
    for (const [locale, hash] of locales) same.set(hash, [...(same.get(hash) ?? []), locale])
    for (const group of same.values()) if (group.length > 1) report(`identical: ${file}: ${group.join(', ')}`)
  }
} else {
  const there = byFile(lines(git(['ls-tree', '-r', arg])).map(l => [l.split('\t')[1], l.split(/\s+/)[2]]))
  for (const [file, locales] of here) {
    const other = there.get(file) ?? new Map()
    for (const [locale, hash] of locales) {
      if (other.get(locale) === hash) continue
      const from = [...other].filter(([, h]) => h === hash).map(([l]) => l)
      if (from.length) report(`wrong language: ${file}: ${locale} holds ${from.join(' or ')}`)
    }
  }
  const moved = new Set(paths.map(p => /^(.+)\/src\/androidMain\//.exec(p)?.[1]).filter(Boolean))
  for (const p of paths) {
    const module = /^(.+)\/src\/main\/res\//.exec(p)?.[1]
    if (module && moved.has(module)) report(`left behind: ${p}`)
  }
  for (const [, source] of fs.readFileSync('crowdin.yml', 'utf8').matchAll(/source:\s*\/(\S+)/g))
    if (!fs.existsSync(source)) report(`crowdin.yml lists a missing file: ${source}`)
}
console.log(problems ? `${problems} found` : 'nothing found')
process.exit(problems ? 1 : 0)
