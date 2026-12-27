import { mkdirSync, writeFileSync } from 'node:fs'
import { officialInstaller } from '../android/android-package.ts'
import { studioPackage } from './distribution.ts'
import { launcherVersion } from '../version.ts'

if (process.argv.length > 2)
  throw new Error(
    'npm run package only uses the verified upstream installer. Use npm run release to build one.',
  )

const { name, data } = studioPackage(launcherVersion(), await officialInstaller())
const output = 'dist/' + name
mkdirSync('dist', { recursive: true })
writeFileSync(output, data)
console.log('Wrote', output)
