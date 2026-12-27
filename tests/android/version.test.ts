import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, utimesSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { test, type TestContext } from 'node:test'

const manifest = 'android/app/AndroidManifest.xml'
const service = 'android/service/java/com/gen5w/launcher/svc/HomeSwitcher.java'
const lock = 'package-lock.json'
const release = { version: '1.2.3', androidVersionCode: 42 }

function fixture(t: TestContext) {
  mkdirSync('build', { recursive: true })
  const dir = mkdtempSync('build/version-')
  t.after(() => rmSync(dir, { recursive: true, force: true }))
  const read = (path: string) => readFileSync(join(dir, path), 'utf8')
  function write(path: string, text: string) {
    const file = join(dir, path)
    mkdirSync(dirname(file), { recursive: true })
    writeFileSync(file, text)
  }
  function run(mode: string, ref = 'refs/heads/main') {
    return spawnSync(process.execPath, ['--import', 'tsx', resolve('scripts/version.ts'), mode], {
      cwd: dir,
      env: { ...process.env, GITHUB_REF: ref },
      encoding: 'utf8',
    })
  }
  write('package.json', JSON.stringify(release))
  write(manifest, '<manifest android:versionName="1.2.2" android:versionCode="41"/>\r\n')
  write(service, 'private static final int EXPECTED_APP_VERSION_CODE = 41;\r\n')
  write(
    lock,
    JSON.stringify(
      {
        version: '1.2.2',
        packages: { '': { version: '1.2.2' }, 'node_modules/example': { version: '1.2.2' } },
      },
      null,
      2,
    ) + '\n',
  )
  return { dir, read, write, run }
}

test('check reports stale files without writing, sync changes only release fields once', (t) => {
  const { dir, read, run } = fixture(t)
  const files = [manifest, service, lock]
  const before = files.map(read)
  const stale = run('check')
  assert.equal(stale.status, 1)
  for (const path of files) assert.ok(stale.stderr.includes(path), stale.stderr)
  assert.deepEqual(files.map(read), before)

  const sync = run('sync')
  assert.equal(sync.status, 0, sync.stderr)
  assert.equal(read(manifest), '<manifest android:versionName="1.2.3" android:versionCode="42"/>\r\n')
  assert.equal(read(service), 'private static final int EXPECTED_APP_VERSION_CODE = 42;\r\n')
  assert.deepEqual(JSON.parse(read(lock)), {
    version: '1.2.3',
    packages: { '': { version: '1.2.3' }, 'node_modules/example': { version: '1.2.2' } },
  })

  for (const path of files) utimesSync(join(dir, path), 100, 100)
  assert.equal(run('sync').status, 0)
  assert.equal(run('check').status, 0)
  for (const path of files) assert.equal(statSync(join(dir, path)).mtimeMs, 100000)
})

test('release tags must match the package version, branches are unrestricted', (t) => {
  const { run } = fixture(t)
  assert.equal(run('sync').status, 0)
  assert.equal(run('check', 'refs/tags/v1.2.3').status, 0)
  assert.equal(run('check', 'refs/heads/v1.2.4').status, 0)
  const wrong = run('check', 'refs/tags/v1.2.4')
  assert.equal(wrong.status, 1)
  assert.match(wrong.stderr, /v1\.2\.4.*v1\.2\.3/)
})

test('invalid release fields and missing targets fail before sync writes any files', (t) => {
  const { read, write, run } = fixture(t)
  const original = read(manifest)
  for (const version of ['v1.2.3', '1.02.3', '1.2']) {
    write('package.json', JSON.stringify({ ...release, version }))
    assert.match(run('check').stderr, /package.json version/)
  }
  for (const androidVersionCode of [0, -1, 1.5, '42', 2_100_000_001]) {
    write('package.json', JSON.stringify({ ...release, androidVersionCode }))
    assert.match(run('sync').stderr, /androidVersionCode/)
  }
  write('package.json', JSON.stringify(release))
  write(service, '')
  assert.equal(run('sync').status, 1)
  assert.equal(read(manifest), original)
})
