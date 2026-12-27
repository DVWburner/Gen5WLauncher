import { readFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { strFromU8, unzipSync } from 'fflate'
import { installerName, officialInstaller } from '../android/android-package.ts'
import { studioArchive } from './distribution.ts'
import { launcherVersion } from '../version.ts'

function localInstaller(version: string) {
  const usb = readFileSync('dist/' + installerName(version))
  const pkg = unzipSync(usb)['packages/gen5w.launcher.zip']
  const data = pkg && unzipSync(pkg)['NEMESIS.data']
  const fields = data && strFromU8(data).split(/\r?\n/)
  if (!fields?.includes('package-version=' + version))
    throw new Error(`Expected a local NEMESIS installer for v${version}. Run npm run build:android.`)
  return usb
}

const version = launcherVersion()
const output = 'dist/Gen5WStudio-v' + version + '-web.zip'
const installer = process.argv.includes('--local-installer')
  ? localInstaller(version)
  : await officialInstaller()
const archive = studioArchive(readFileSync('studio/dist/index.html'), installer)
mkdirSync('dist', { recursive: true })
writeFileSync(output, archive)
console.log('Wrote', output)
