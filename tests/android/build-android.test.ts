import { strict as assert } from 'node:assert'
import { test } from 'node:test'
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { unzipSync, zipSync } from 'fflate'
import { launcherVersion } from '../../scripts/version.ts'
import {
  installerName,
  launcherArchives,
  shellScript,
  verifyInstaller,
} from '../../scripts/android/android-package.ts'

test('NEMESIS USB wrapper preserves the launcher package and release metadata', () => {
  const version = launcherVersion()
  const apk = Buffer.from('signed APK')
  const service = Buffer.from(zipSync({ 'classes.dex': Buffer.from('classes') }))
  const { inner, usb } = launcherArchives(version, apk, service)
  const stick = unzipSync(usb)
  assert.equal(installerName(version), `gen5w-launcher-${version}-nemesis.zip`)
  assert.deepEqual(Object.keys(stick).sort(), ['NEMESIS.data', 'README.txt', 'packages/gen5w.launcher.zip'])
  assert.equal(
    Buffer.from(stick['NEMESIS.data']).toString(),
    '[nemesis]\nversion=1.0\ntype=install\npath=packages/gen5w.launcher.zip\n',
  )
  assert.ok(Buffer.from(stick['README.txt']).toString().includes(`Gen5W Theme Launcher v${version}`))
  assert.deepEqual(stick['packages/gen5w.launcher.zip'], inner)
  const pkg = unzipSync(inner)
  assert.deepEqual(Object.keys(pkg).sort(), [
    'NEMESIS.data',
    'app/Gen5WLauncher.apk',
    'scripts/postinstall.sh',
    'scripts/preinstall.sh',
    'scripts/preuninstall.sh',
    'svc/home-switcher.jar',
    'svc/home-switcher.sh',
  ])
  assert.deepEqual(Buffer.from(pkg['app/Gen5WLauncher.apk']), apk)
  assert.deepEqual(Buffer.from(pkg['svc/home-switcher.jar']), service)
  const meta = Buffer.from(pkg['NEMESIS.data']).toString()
  assert.match(meta, /^id=gen5w\.launcher$/m)
  assert.ok(meta.includes(`package-version=${version}\n`))
  assert.doesNotMatch(meta, /^depends=|hmgapi|@PACKAGE_VERSION@/im)
  for (const [name, data] of Object.entries({ ...stick, ...pkg })) {
    if (/\.(sh|data|txt)$/.test(name)) assert.ok(!data.includes(13), name)
  }
})

test('invalid service and mismatched upstream installer cannot ship', () => {
  assert.throws(
    () => launcherArchives(launcherVersion(), Buffer.alloc(0), Buffer.from(zipSync({}))),
    /classes.dex/,
  )
  assert.throws(() => verifyInstaller(Buffer.from('corrupt installer')), /pinned/)
})

test('KitKat script packaging normalizes Windows text and rejects unsupported commands', (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'launcher-script-'))
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const file = join(dir, 'test.sh')
  writeFileSync(file, '\uFEFF#!/system/bin/sh\r\n# sed is unavailable\r\necho test\r\n')
  assert.equal(shellScript(file).toString(), '#!/system/bin/sh\n# sed is unavailable\necho test\n')
  for (const cmd of ['echo hi | sed -e s/x/y/', 'umount -l /missing', 'busybox sh']) {
    writeFileSync(file, '#!/system/bin/sh\n' + cmd + '\n')
    assert.throws(() => shellScript(file), /KitKat/)
  }
})
