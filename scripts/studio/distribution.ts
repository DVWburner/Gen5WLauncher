import { readFileSync, readdirSync } from 'node:fs'
import { zipSync, type Zippable } from 'fflate'
import { installerName } from '../android/android-package.ts'
import pkg from '../../package.json' with { type: 'json' }

const distributionPaths = {
  'android/app/': 'app/',
  'android/service/': 'svc/',
  'android/shared/': 'shared/',
  'android/nemesis/': 'nemesis/',
  'studio/frontend/': 'src/',
  'studio/backend/': 'server/',
  'studio/shared/': 'src/',
  'scripts/android/': 'scripts/',
  'tests/android/': 'tests/',
  'tests/studio/': 'tests/',
  'tools/usb-recon/': 'usb-recon/',
  '../../package.json': '../package.json',
  '../shared/model.ts': '../src/model.ts',
}

function distributionText(text: string) {
  for (const [source, target] of Object.entries(distributionPaths)) text = text.replaceAll(source, target)
  return text
}

export function studioPackage(version: string, installer: Uint8Array) {
  return {
    name: `Gen5WStudio-v${version}-web.zip`,
    data: studioArchive(readFileSync('studio/dist/index.html'), installer),
  }
}

export function studioArchive(html: Buffer, installer: Uint8Array) {
  const files: Zippable = {}
  function textFile(file: string) {
    return Buffer.from(distributionText(readFileSync(file, 'utf8')))
  }

  function includeDirectory(path: string, destination: string) {
    for (const item of readdirSync(path, { withFileTypes: true })) {
      const file = path + item.name
      const target = destination + item.name
      if (item.isDirectory()) includeDirectory(file + '/', target + '/')
      else if (item.isFile() && !item.name.startsWith('.'))
        files[target] =
          file.startsWith('studio/backend/') && file.endsWith('.ts') ? textFile(file) : readFileSync(file)
    }
  }
  for (const dir of ['android/app/assets/packs/default/', 'studio/backend/']) {
    includeDirectory(dir, distributionText(dir))
  }
  files['package-lock.json'] = readFileSync('package-lock.json')
  files['studio/dist/index.html'] = html
  files.LICENSE = readFileSync('LICENSE')
  for (const file of [
    'README.md',
    'studio/shared/model.ts',
    'scripts/android/android-package.ts',
    'scripts/android/fetch-installer.ts',
  ])
    files[distributionText(file)] = textFile(file)
  const scripts = {
    start: distributionText(pkg.scripts.start),
    installer: distributionText(pkg.scripts.installer),
  }
  files['package.json'] = Buffer.from(JSON.stringify({ ...pkg, scripts }, null, 2))
  files['dist/' + installerName(pkg.version)] = installer
  return zipSync(files)
}
