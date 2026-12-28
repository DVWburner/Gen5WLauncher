import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { tmpdir } from 'node:os'
import { createStudio } from '../../studio/backend/app.ts'
import { storeURL } from '../../studio/backend/store.ts'

test('Web Studio rejects requests from another site and obsolete layouts', async (t) => {
  const root = mkdtempSync(join(tmpdir(), 'gen5w-http-'))
  const app = createStudio(root)
  t.after(async () => {
    await app.close()
    rmSync(root, { recursive: true, force: true })
  })
  for (const headers of [{ host: 'remote.invalid' }, { origin: 'https://example.com' }]) {
    const r = await app.inject({ method: 'POST', url: '/api/packs', payload: {}, headers })
    assert.equal(r.statusCode, 403)
  }
  const { key, layout, revision } = (
    await app.inject({ method: 'POST', url: '/api/packs', payload: { starter: true } })
  ).json()
  const path = '/api/packs/' + key
  layout.name = 'Edited elsewhere'
  assert.equal(
    (await app.inject({ method: 'PUT', url: path, payload: { layout, revision } })).statusCode,
    200,
  )
  for (const [url, payload] of [
    [path + '/export', { revision }],
    [path + '/clean', { revision }],
    ['/api/packs/usb', { active: key, keys: [key], revision }],
  ] as const) {
    const request = await app.inject({ method: 'POST', url, payload })
    assert.equal(request.statusCode, 409, url)
  }
  assert.equal((await app.inject(path + '/folder?revision=' + revision)).statusCode, 409)
})
test('store downloads stay on the market host', () => {
  assert.throws(() => storeURL('https://example.org/file.zip'))
  assert.throws(() => storeURL('//example.org/file.zip'))
  assert.equal(storeURL('/downloads/test.zip').href, 'https://market.ioniqthemes.com/downloads/test.zip')
})

test('ambiguous layer IDs cannot enter the workspace', async (t) => {
  const root = mkdtempSync(join(tmpdir(), 'studio-id-'))
  const app = createStudio(root)
  t.after(async () => {
    await app.close()
    rmSync(root, { recursive: true, force: true })
  })
  const response = await app.inject({
    method: 'POST',
    url: '/api/packs',
    payload: {
      layout: {
        root: {
          layout: 'freeform',
          children: [
            { id: 'dup', kind: 'text' },
            { id: 'dup', kind: 'clock' },
          ],
        },
      },
    },
  })
  assert.equal(response.statusCode, 400)
  assert.match(response.json().error, /Duplicate layer ID/)
  assert.deepEqual((await app.inject('/api/packs')).json(), [])
})

test('store catalog, account, import, upload and deletion use the documented API without live writes', async (t) => {
  const root = mkdtempSync(join(tmpdir(), 'studio-store-'))
  const app = createStudio(root)
  t.after(async () => {
    await app.close()
    rmSync(root, { recursive: true, force: true })
  })
  const { key, revision } = (
    await app.inject({ method: 'POST', url: '/api/packs', payload: { starter: true } })
  ).json()
  const thumbnail = (
    await (
      await import('sharp')
    )
      .default({ create: { width: 960, height: 360, channels: 3, background: 'black' } })
      .png()
      .toBuffer()
  ).toString('base64')
  const exported = await app.inject({
    method: 'POST',
    url: '/api/packs/' + key + '/export',
    payload: { thumbnail, revision },
  })
  assert.equal(exported.statusCode, 200)
  const listing = {
    id: 'default',
    name: 'Sample',
    downloadUrl: '/downloads/sample.zip',
    fileSizeBytes: exported.rawPayload.length,
  }
  const headers = { authorization: 'Bearer session' }
  let published = false,
    deleted = false
  t.mock.method(globalThis, 'fetch', async (url: URL, init: RequestInit) => {
    assert.equal(url.origin, 'https://market.ioniqthemes.com')
    if (url.pathname === '/api/v1/auth/login') return Response.json({ token: 'session' })
    if (url.pathname === listing.downloadUrl) return new Response(Uint8Array.from(exported.rawPayload))
    assert.deepEqual(init.headers, headers)
    if (init.method === 'POST') {
      const data = init.body as FormData
      assert.equal(JSON.parse(String(data.get('metadata'))).id, 'default')
      assert.equal((data.get('package') as File).type, 'application/zip')
      assert.equal((data.get('thumbnail') as File).type, 'image/png')
      published = true
      return Response.json({ ok: true })
    }
    if (init.method === 'DELETE') {
      assert.equal(url.pathname, '/api/v1/themes/default')
      deleted = true
      return Response.json({ ok: true })
    }
    return Response.json({ items: [listing] })
  })
  assert.equal(
    (
      await app.inject({
        method: 'POST',
        url: '/api/store/auth/login',
        payload: { username: 'tester', password: 'test' },
      })
    ).json().token,
    'session',
  )
  assert.equal((await app.inject({ url: '/api/store', headers })).json().themes[0].id, 'default')
  const dl = await app.inject({ method: 'POST', url: '/api/store/download', payload: listing })
  assert.equal(dl.json().layout.id, 'default')
  assert.equal(
    (await app.inject({ method: 'POST', url: '/api/store/download', payload: { ...listing, sha256: '00' } }))
      .statusCode,
    400,
  )
  assert.equal(
    (
      await app.inject({
        method: 'POST',
        url: '/api/store/publish',
        headers,
        payload: { key, thumbnail, revision },
      })
    ).statusCode,
    200,
  )
  await app.inject({ method: 'DELETE', url: '/api/store/default', headers })
  assert.ok(published && deleted)
})
