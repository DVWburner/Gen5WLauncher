import { strict as assert } from 'node:assert'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { unzipSync } from 'fflate'
import { developmentDist } from './signing.ts'
import { launcherVersion } from '../version.ts'
import { digest, installerName, officialInstaller, packageName } from './android-package.ts'

function compare(name: string, release: Uint8Array, built: Uint8Array) {
  const upstream = unzipSync(release)
  const local = unzipSync(built)
  assert.deepEqual(Object.keys(local).sort(), Object.keys(upstream).sort(), name)
  for (const [entry, data] of Object.entries(upstream)) {
    const path = name + '/' + entry
    if (name.endsWith('.apk') && entry === 'META-INF/GEN5WLAU.RSA') continue
    if (/\.(jar|apk|zip)$/.test(entry)) compare(path, data, local[entry])
    else assert.equal(digest(local[entry]), digest(data), path)
  }
}

const version = launcherVersion()
const name = installerName(version)
const local = readFileSync(join(developmentDist, name))
const release = await officialInstaller()
assert.notEqual(
  digest(local),
  digest(release),
  'Run npm run build:android first. This is the upstream download.',
)
compare(name, release, local)
assert.deepEqual(
  Buffer.from(unzipSync(local)['packages/gen5w.launcher.zip']),
  readFileSync(join(developmentDist, packageName(version))),
)
console.log('All launcher payload files match upstream, excluding the APK signer certificate and signature.')
