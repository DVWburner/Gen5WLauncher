import { test, type TestContext } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, rmSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { tmpdir } from 'node:os'
import { unzipSync } from 'fflate'
import { createStudio } from '../../studio/backend/app.ts'
import { emulatorSerial, previewSession, type PreviewDevice } from '../../scripts/android/preview-session.ts'
import type { AndroidPreview } from '../../studio/shared/android-preview.ts'
import { androidTelemetry } from '../../studio/frontend/preview/android.tsx'
import { sensors } from '../../studio/frontend/preview/telemetry.ts'
import type { Pack } from '../../studio/frontend/api.ts'

test('preview targets only an explicitly selected or sole online emulator', () => {
  const devices = 'List of devices attached\r\n123456\tdevice\r\nemulator-5554\toffline\r\n'
  assert.throws(() => emulatorSerial(devices), /Start an Android emulator/)
  const one = devices + 'emulator-5556\tdevice\r\n'
  assert.equal(emulatorSerial(one), 'emulator-5556')
  assert.throws(() => emulatorSerial(one, '123456'), /ANDROID_SERIAL/)
  const two = one + 'emulator-5558\tdevice\r\n'
  assert.throws(() => emulatorSerial(two), /ANDROID_SERIAL/)
  assert.equal(emulatorSerial(two, 'emulator-5558'), 'emulator-5558')
})

function fixture(t: TestContext, publish?: PreviewDevice['publish']) {
  const root = mkdtempSync(join(tmpdir(), 'studio-preview-'))
  const app = createStudio(
    join(root, 'library'),
    {
      starter: resolve('android/app/assets/packs/default'),
      openFolder: async () => assert.fail('Preview must not launch the file manager'),
      chooseFolder: async () => mkdtempSync(join(root, 'project-')),
    },
    publish &&
      previewSession({
        autoStart: true,
        packaged: false,
        lockFile: join(root, 'preview.sqlite'),
        launch: async () => ({ serial: 'emulator-5554', publish, stop: async () => {} }),
      }),
  )
  t.after(async () => {
    await app.close()
    rmSync(root, { recursive: true, force: true })
  })
  const post = (payload: AndroidPreview) =>
    app.inject({ method: 'POST', url: '/api/android-preview', payload })
  async function pack(): Promise<AndroidPreview> {
    const reply = await app.inject({ method: 'POST', url: '/api/packs', payload: { starter: true } })
    const { key, layout } = reply.json<Pack>()
    return { key, layout, assetVersion: 'first', telemetry: { 'hv.soc': '58' }, pages: {} }
  }
  return { app, post, pack }
}

test('preview sends display units for climate, media and fuel economy without mutating Studio', async (t) => {
  const { pack } = fixture(t)
  const { layout } = await pack()
  const sim = sensors({ ...layout.tokens, speedUnit: 'kmh' }, { 'climate.temp_unit': 'F' })
  const playing = androidTelemetry(sim)
  assert.equal(playing['media.state'], 'PLAYING')
  assert.equal(playing['climate.driver_temp'], '72')
  assert.equal(playing['hev.average'], '18.1 km/L')
  assert.equal(sim.values['climate.driver_temp'], '22.22')
  const paused = androidTelemetry(sensors(layout.tokens, { 'media.playing': '0', 'climate.temp_unit': 'C' }))
  assert.equal(paused['media.state'], 'PAUSED')
  assert.equal(paused['climate.driver_temp'], '22')
})

test('preview is unavailable without a desktop session', async (t) => {
  const { post, pack } = fixture(t)
  assert.equal((await post(await pack())).statusCode, 404)
})

test('preview mirrors unsaved edits and pages, refreshing assets only on upload or pack switch', async (t) => {
  const files: { name: string; bytes: Buffer }[] = []
  const { app, post, pack } = fixture(t, async (name, bytes) => {
    files.push({ name, bytes })
  })
  const state = await pack()
  assert.equal((await post({ ...state, key: '../../' })).statusCode, 400)
  state.layout.name = 'Draft'
  state.layout.root = {
    id: 'pager',
    layout: 'pager',
    children: [
      { id: 'first', kind: 'text' },
      { id: 'second', kind: 'text' },
    ],
  }
  state.pages = { pager: 2 } // Last page was deleted, clamp to the second.
  assert.equal((await post(state)).statusCode, 200)
  assert.ok(unzipSync(files[0].bytes)['icons/home.svg'])
  const data = JSON.parse(files[1].bytes.toString())
  assert.equal(data.layout.name, 'Draft')
  assert.deepEqual(data.pages, { second: true })
  assert.deepEqual(data.telemetry, state.telemetry)
  assert.notEqual((await app.inject('/api/packs/' + state.key)).json().layout.name, 'Draft')
  await post({ ...state, telemetry: { speed: '13' } })
  await post({ ...state, assetVersion: 'second' })
  await post(await pack())
  assert.deepEqual(
    files.map((f) => f.name),
    ['pack.zip', 'state.json', 'state.json', 'pack.zip', 'state.json', 'pack.zip', 'state.json'],
  )
})

test('preview coalesces updates while an asset transfer is in flight', async (t) => {
  let release!: () => void
  const transfer = new Promise<void>((resolve) => {
    release = resolve
  })
  const revisions: string[] = []
  const { app, post, pack } = fixture(t, async (name, bytes) => {
    if (name === 'pack.zip') await transfer
    else revisions.push(JSON.parse(bytes.toString()).telemetry.speed)
  })
  app.addHook('preHandler', async (req) => {
    if ((req.body as AndroidPreview).telemetry?.speed === '30') setImmediate(release)
  })
  const state = await pack()
  const requests = ['10', '20', '30'].map((speed) =>
    post({ ...state, telemetry: { speed } }).then((r) => r.statusCode),
  )
  assert.deepEqual(await Promise.all(requests), [200, 200, 200])
  assert.deepEqual(revisions, ['30'])
})

test('stopping during an asset transfer cancels the upload without reporting an error', async (t) => {
  const { app, post, pack } = fixture(t, async () => {
    await app.inject({ method: 'PUT', url: '/api/settings/android', payload: { enabled: false } })
    throw new Error('Aborted')
  })
  assert.equal((await post(await pack())).statusCode, 200)
  assert.equal((await app.inject('/api/settings/android')).json().phase, 'idle')
})

test('only one preview starts across profiles, and stop, failed start and quit release it', async (t) => {
  const dir = mkdtempSync(join(tmpdir(), 'preview-lock-'))
  const lockFile = join(dir, 'session.sqlite')
  let finishStart!: () => void
  let finishStop!: () => void
  const starting = new Promise<void>((resolve) => {
    finishStart = resolve
  })
  const stopping = new Promise<void>((resolve) => {
    finishStop = resolve
  })
  let launches = 0
  let stops = 0
  const session = previewSession({
    packaged: true,
    lockFile,
    async launch() {
      launches++
      await starting
      if (launches === 2) throw Error('SDK missing')
      return {
        serial: 'emulator-5554',
        publish: async () => {},
        async stop() {
          stops++
          await stopping
        },
      }
    },
  })
  function profile(name: string) {
    const app = createStudio(join(dir, name), undefined, session)
    const status = async (enabled?: boolean) =>
      (
        await app.inject({
          method: enabled === undefined ? 'GET' : 'PUT',
          url: '/api/settings/android',
          payload: enabled === undefined ? undefined : { enabled },
        })
      ).json()
    return { app, status }
  }
  const a = profile('one')
  const b = profile('two')
  t.after(async () => {
    finishStart()
    finishStop()
    await Promise.all([a.app.close(), b.app.close()])
    rmSync(dir, { recursive: true, force: true })
  })
  assert.deepEqual(await a.status(), { phase: 'idle', packaged: true })
  await Promise.all([a.status(true), a.status(true)])
  assert.equal((await a.status()).phase, 'starting')
  assert.match((await b.status(true)).message, /already in use/)
  assert.equal(launches, 1)
  finishStart()
  await new Promise<void>((resolve) => setImmediate(resolve))
  assert.equal((await a.status()).serial, 'emulator-5554')
  await a.status(true)
  assert.equal(launches, 1)
  await a.status(false)
  assert.equal((await a.status()).phase, 'stopping')
  assert.match((await b.status(true)).message, /already in use/)
  finishStop()
  await new Promise<void>((resolve) => setImmediate(resolve))
  assert.equal((await a.status()).phase, 'idle')
  await b.status(true)
  assert.equal((await b.status()).message, 'SDK missing')
  await b.status(true)
  assert.equal((await b.status()).phase, 'running')
  await b.app.close()
  assert.equal(stops, 2)
  await a.status(true)
  assert.equal((await a.status()).phase, 'running')
})

test('closing Studio cancels preview startup before releasing the session', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'preview-cancel-'))
  let cancelled = false
  const session = previewSession({
    autoStart: true,
    packaged: false,
    lockFile: join(dir, 'lock.sqlite'),
    launch: async (signal) => {
      return new Promise((_, reject) =>
        signal.addEventListener('abort', () => {
          cancelled = true
          reject(signal.reason)
        }),
      )
    },
  })
  const app = createStudio(dir, undefined, session)
  await app.ready()
  await app.close()
  assert.equal(cancelled, true)
  rmSync(dir, { recursive: true, force: true })
})
