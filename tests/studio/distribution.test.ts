import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { test } from 'node:test'
import { unzipSync, strFromU8, zipSync } from 'fflate'
import { launcherArchives, installerName } from '../../scripts/android/android-package.ts'
import { launcherVersion } from '../../scripts/version.ts'
import { studioArchive } from '../../scripts/studio/distribution.ts'

test('the standalone Studio ZIP loads its own server and starter theme', (t) => {
  const version = launcherVersion()
  const service = Buffer.from(zipSync({ 'classes.dex': Buffer.from('service') }))
  const { usb, inner } = launcherArchives(version, Buffer.from('local APK'), service)
  const files = unzipSync(studioArchive(Buffer.from('editor'), usb))
  const pkg = JSON.parse(strFromU8(files['package.json']))
  assert.equal(pkg.scripts.start, 'node --import tsx server/start.ts')
  assert.deepEqual(Object.keys(pkg.scripts), ['start'])
  assert.ok(files['server/start.ts'])
  assert.ok(!Object.keys(files).some((path) => path.startsWith('scripts/')))
  assert.ok(files['src/model.ts'])
  assert.deepEqual(files['dist/' + installerName(version)], usb)

  mkdirSync('build', { recursive: true })
  const dir = mkdtempSync('build/studio-')
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  for (const [path, data] of Object.entries(files)) {
    const file = join(dir, path)
    mkdirSync(dirname(file), { recursive: true })
    writeFileSync(file, data)
  }
  const smokeTest = `
    import assert from 'node:assert/strict'
    import { createStudio } from './server/app.ts'
    const app = createStudio()
    assert.equal((await app.inject('/')).body, 'editor')
    const result = await app.inject({ method: 'POST', url: '/api/packs', payload: { starter: true } })
    assert.equal(result.json().layout.id, 'default')
    const response = await app.inject({ method: 'POST', url: '/api/packs/usb', payload: { keys: [], installer: true } })
    assert.equal(response.statusCode, 200)
    process.stdout.write(response.rawPayload)
    await app.close()
  `
  const exported = execFileSync(
    process.execPath,
    ['--import', 'tsx', '--input-type=module', '-e', smokeTest],
    {
      cwd: dir,
      env: { ...process.env, GEN5W_INSTALLER: '', GEN5W_WORKSPACE: 'studio/workspaces' },
    },
  )
  assert.deepEqual(unzipSync(exported)['packages/gen5w.launcher.zip'], inner)
})
