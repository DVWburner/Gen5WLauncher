import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { test, type TestContext } from 'node:test'
import { launcherSigning, verifyPublisher } from '../../scripts/android/signing.ts'

const publisher = '5f1e2c1ecf25f916856b849830990fe9f1b0ed8360960f22db80d5f8d80eedf2'
const certificate = 'Signer #1 certificate SHA-256 digest: ' + publisher
const count = 'Number of signers: 1'

test('release requires one signer and the publisher certificate reported by apksigner', () => {
  const report = [
    'Verifies',
    count,
    'Signer #1 certificate DN: CN=Gen5W Launcher',
    certificate,
    'Signer #1 public key SHA-256 digest: ' + '0'.repeat(64),
  ].join('\r\n')
  verifyPublisher(report)
  for (const invalid of [
    certificate,
    count,
    report.replace('signers: 1', 'signers: 2'),
    report + '\n' + certificate.replace('#1', '#2'),
    report.replace(publisher, '0'.repeat(64)),
    report.replace('certificate SHA-256', 'public key SHA-256'),
  ])
    assert.throws(() => verifyPublisher(invalid), /publisher certificate/)
})

test('development keeps signing files and output separate from publisher paths', () => {
  const signing = launcherSigning('launcher')
  assert.deepEqual(launcherSigning('package'), signing)
  assert.equal(signing.kind, 'development')
  assert.equal(signing.key, join('keys', 'development', 'gen5w-launcher-app.p12'))
  assert.equal(signing.passwordFile, join('keys', 'development', 'gen5w-launcher-app.pass'))
  assert.equal(signing.output, join('dist', 'development'))
})

function fixture(t: TestContext) {
  mkdirSync('build', { recursive: true })
  const cwd = mkdtempSync('build/signing-')
  t.after(() => rmSync(cwd, { recursive: true, force: true }))
  function run(script: string, args: string[], password = '') {
    const result = spawnSync(process.execPath, ['--import', 'tsx', resolve('scripts', script), ...args], {
      cwd,
      env: { ...process.env, GEN5W_KEYSTORE_PASS: password, GEN5W_FRAMEWORK_RES: '' },
      encoding: 'utf8',
    })
    assert.equal(result.status, 1, result.stderr)
    assert.equal(existsSync(join(cwd, 'dist')), false)
    return result.stderr
  }
  return { cwd, run }
}

test('release never generates a publisher key or falls back to password files', (t) => {
  const { cwd, run } = fixture(t)
  const build = 'android/build-android.ts'
  assert.match(run(build, ['release'], 'test-password'), /gen5w-launcher-app\.p12/)
  const keys = join(cwd, 'keys')
  assert.equal(existsSync(keys), false)

  mkdirSync(join(keys, 'development'), { recursive: true })
  const key = join(keys, 'gen5w-launcher-app.p12')
  writeFileSync(key, 'test-key')
  for (const dir of [keys, join(keys, 'development')])
    writeFileSync(join(dir, 'gen5w-launcher-app.pass'), 'local-password')
  assert.match(run(build, ['release']), /GEN5W_KEYSTORE_PASS/)
  assert.equal(readFileSync(key, 'utf8'), 'test-key')
})

test('launcher packaging requires the stock Gen5W framework before compilation', (t) => {
  const { cwd, run } = fixture(t)
  const build = 'android/build-android.ts'
  for (const target of ['launcher', 'package']) assert.match(run(build, [target]), /framework-res\.apk/)
  assert.equal(existsSync(join(cwd, 'keys')), false)

  mkdirSync(join(cwd, 'keys'))
  writeFileSync(join(cwd, 'keys', 'gen5w-launcher-app.p12'), 'test-key')
  assert.match(run(build, ['release'], 'test-password'), /framework-res\.apk/)
})

test('the CLI rejects extra signing targets and local installer overrides', (t) => {
  const { run } = fixture(t)
  assert.match(run('android/build-android.ts', ['launcher', 'release']), /single Android build target/)
  assert.match(
    run('android/build-android.ts', ['package', '--local-installer']),
    /single Android build target/,
  )
})
