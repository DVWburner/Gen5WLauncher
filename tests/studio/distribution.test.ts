import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { test } from 'node:test'
import { unzipSync, strFromU8 } from 'fflate'
import { studioArchive } from '../../scripts/studio/distribution.ts'

test('the standalone Studio ZIP loads its own server and starter theme', (t) => {
  const files = unzipSync(studioArchive(Buffer.from('editor'), Buffer.from('installer')))
  const pkg = JSON.parse(strFromU8(files['package.json']))
  assert.equal(pkg.scripts.start, 'node --import tsx server/start.ts')
  assert.equal(pkg.scripts.installer, 'node --import tsx scripts/fetch-installer.ts')
  assert.ok(files['server/start.ts'])
  assert.ok(files['scripts/fetch-installer.ts'])
  assert.ok(files['src/model.ts'])
  assert.equal(strFromU8(files['dist/gen5w-launcher-' + pkg.version + '-nemesis.zip']), 'installer')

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
    await app.close()
  `
  execFileSync(process.execPath, ['--import', 'tsx', '--input-type=module', '-e', smokeTest], {
    cwd: dir,
    env: { ...process.env, GEN5W_WORKSPACE: 'studio/workspaces' },
  })
})
