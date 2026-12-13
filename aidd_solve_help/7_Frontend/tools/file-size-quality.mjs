import { mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs'
import { basename } from 'node:path'

const component = basename(process.cwd())
const config = {
  backend: { root: 'src/main/java', include: /\.java$/, out: 'target/quality' },
  frontend: { root: 'src', include: /\.(tsx?|js|css)$/, out: '.sonar/quality' },
}[component]
if (!config) throw new Error('Run from backend or frontend')

const limit = 1000
const rule = { id: 'large-file', shortDescription: { text: 'Более 1000 непустых строк в файле' } }
const results = []
function visit(dir) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const file = dir + '/' + entry.name
    if (entry.isDirectory()) visit(file)
    if (!entry.isFile() || !config.include.test(file) || file.endsWith('.d.ts')) continue
    const lines = readFileSync(file, 'utf8').split('\n').filter(line => line.trim()).length
    if (lines <= limit) continue
    results.push({
      ruleId: rule.id, level: 'warning',
      message: { text: `В файле ${lines} непустых строк. Рассмотрите разделение по обязанностям.` },
      locations: [{ physicalLocation: { artifactLocation: { uri: encodeURI(file).replaceAll('#', '%23').replaceAll('?', '%3F') } } }],
    })
  }
}
visit(config.root)
mkdirSync(config.out, { recursive: true })
const path = config.out + '/file-size.sarif'
writeFileSync(path, JSON.stringify({
  version: '2.1.0',
  runs: [{ tool: { driver: { name: 'NadooFileSize', rules: [rule] } }, results }],
}, null, 2))

// Preserve the maintainability classification for this single file-size rule.
const [run] = JSON.parse(readFileSync(path, 'utf8')).runs
const issues = run.results.map(result => ({
  ruleId: result.ruleId,
  primaryLocation: {
    message: result.message.text,
    filePath: decodeURIComponent(result.locations[0].physicalLocation.artifactLocation.uri),
  },
}))
writeFileSync(config.out + '/file-size.json', JSON.stringify({
  rules: [{
    id: rule.id, engineId: run.tool.driver.name, name: rule.shortDescription.text,
    description: 'Большие файлы усложняют навигацию и сопровождение кода.',
    cleanCodeAttribute: 'MODULAR', type: 'CODE_SMELL', severity: 'MINOR',
    impacts: [{ softwareQuality: 'MAINTAINABILITY', severity: 'LOW' }],
  }],
  issues,
}, null, 2))
console.log(path, issues.length, 'large files')
