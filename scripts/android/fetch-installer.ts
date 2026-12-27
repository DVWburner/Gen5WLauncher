import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { unzipSync } from 'fflate'
import {
  installerName,
  officialInstaller,
  packageName,
  pinnedVersion,
  verifyInstaller,
} from './android-package.ts'

const { version } = JSON.parse(readFileSync('package.json', 'utf8'))
if (version !== pinnedVersion)
  throw new Error('This version has no pinned installer. Run npm run build:android.')
const path = join('dist', installerName(version))
const inner = join('dist', packageName(version))
const usb = existsSync(path) ? readFileSync(path) : await officialInstaller(version)
verifyInstaller(usb)
const pkg = Buffer.from(unzipSync(usb)['packages/gen5w.launcher.zip'])
if (existsSync(inner) && !readFileSync(inner).equals(pkg)) throw new Error(`Refusing to replace ${inner}`)
mkdirSync('dist', { recursive: true })
if (!existsSync(inner)) writeFileSync(inner, pkg, { flag: 'wx' })
if (!existsSync(path)) writeFileSync(path, usb, { flag: 'wx' })
console.log('Verified upstream installer', path, inner)
