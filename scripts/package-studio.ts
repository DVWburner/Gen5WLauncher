import { readFileSync, readdirSync, mkdirSync, writeFileSync } from 'node:fs'
import { zipSync, type Zippable } from 'fflate'
import { installerName, officialInstaller } from './android-package.ts'
import pkg from '../package.json' with { type: 'json' }

const output = 'dist/Gen5WStudio-v' + pkg.version + '-web.zip'
const files: Zippable = {}
function include(path: string) {
  for (const item of readdirSync(path, { withFileTypes: true })) {
    const file = path + '/' + item.name
    if (item.isDirectory()) include(file)
    else if (item.isFile() && !item.name.startsWith('.')) files[file] = readFileSync(file)
  }
}
include('app/assets/packs/default')
include('server')
for (const file of [
  'package-lock.json',
  'studio/dist/index.html',
  'LICENSE',
  'README.md',
  'src/model.ts',
  'scripts/android-package.ts',
  'scripts/fetch-installer.ts',
]) {
  files[file] = readFileSync(file)
}
files['package.json'] = Buffer.from(
  JSON.stringify(
    { ...pkg, scripts: { start: pkg.scripts.start, installer: pkg.scripts.installer } },
    null,
    2,
  ),
)
files['Start-Gen5WStudio.sh'] = [readFileSync('Start-Gen5WStudio.sh'), { os: 3, attrs: 0o100755 << 16 }]
files['dist/' + installerName(pkg.version)] = process.argv.includes('--local-installer')
  ? readFileSync('dist/' + installerName(pkg.version))
  : await officialInstaller(pkg.version)
mkdirSync('dist', { recursive: true })
writeFileSync(output, zipSync(files))
console.log('Wrote', output)
