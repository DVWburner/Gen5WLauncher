import { strict as assert } from 'node:assert'
import { readFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { unzipSync } from 'fflate'
import { developmentDist } from './signing.ts'
import { launcherVersion } from '../version.ts'
import { installerName, packageName } from './android-package.ts'

function compare(name: string, release: Uint8Array, built: Uint8Array) {
  const upstream = unzipSync(release)
  const local = unzipSync(built)
  assert.deepEqual(Object.keys(local).sort(), Object.keys(upstream).sort(), name)
  for (const [entry, data] of Object.entries(upstream)) {
    const path = name + '/' + entry
    if (name.endsWith('.apk') && entry === 'META-INF/GEN5WLAU.RSA') continue
    if (/\.(jar|apk|zip)$/.test(entry)) compare(path, data, local[entry])
    else assert.deepEqual(local[entry], data, path)
  }
}

const version = launcherVersion()
const name = installerName(version)
const reference = process.argv[2]
if (!reference) throw new Error('Usage: npm run compare:android -- path/to/reference-usb.zip')
const built = join(developmentDist, name)
assert.notEqual(resolve(reference), resolve(built), 'Choose a separate reference USB installer.')
const local = readFileSync(built)
compare(name, readFileSync(reference), local)
assert.deepEqual(
  Buffer.from(unzipSync(local)['packages/gen5w.launcher.zip']),
  readFileSync(join(developmentDist, packageName(version))),
)
console.log(
  'All launcher payload files match the local reference, excluding the APK signer certificate and signature.',
)
