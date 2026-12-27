import { readFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { installerName, officialInstaller } from '../android/android-package.ts'
import { studioArchive } from './distribution.ts'
import pkg from '../../package.json' with { type: 'json' }

const output = 'dist/Gen5WStudio-v' + pkg.version + '-web.zip'
const installer = process.argv.includes('--local-installer')
  ? readFileSync('dist/' + installerName(pkg.version))
  : await officialInstaller(pkg.version)
const archive = studioArchive(readFileSync('studio/dist/index.html'), installer)
mkdirSync('dist', { recursive: true })
writeFileSync(output, archive)
console.log('Wrote', output)
