import { useEffect, useState } from 'react'
import { api, type Pack } from './api.ts'
import type { Studio } from './useStudio.ts'
type Listing = {
  name: string
  id: string
  author: string
  thumbnailUrl: string
  description?: string
  category: string
  version: string
  revision: number
  isOwner?: boolean
}
type Catalog = { themes: Listing[]; categories: string[] }
type Session = { token: string; account: { username: string } }
export function Store({ s, thumbnail }: { s: Studio; thumbnail: () => Promise<string> }) {
  const [session, login] = useState<Session>()
  const [catalog, set] = useState<Catalog>({ themes: [], categories: [] })
  const [category, filter] = useState('')
  const [q, search] = useState('')
  const [register, toggle] = useState(false)
  const [loading, wait] = useState(true)
  const [error, fail] = useState('')
  const [refresh, bump] = useState(0)
  const token = session?.token
  useEffect(() => {
    let active = true
    const id = setTimeout(() => {
      wait(true)
      fail('')
      api<Catalog>('store?' + new URLSearchParams({ category, q }), undefined, 'GET', token)
        .then((result) => {
          if (active) set(result)
        })
        .catch((e) => {
          if (active) fail(e.message)
        })
        .finally(() => {
          if (active) wait(false)
        })
    }, 300)
    return () => {
      clearTimeout(id)
      active = false
    }
  }, [q, category, token, refresh])
  return (
    <>
      {session ? (
        <div className="row">
          <strong>{session.account.username}</strong>
          <button onClick={() => login(undefined)}>Sign out</button>
          <button
            className="primary ml-auto"
            disabled={!s.theme}
            onClick={() => {
              if (confirm('Publish ' + s.theme?.name + ' publicly to the Theme Store?'))
                void s.run(async () => {
                  const revision = await s.save()
                  await api(
                    'store/publish',
                    { revision, key: s.pack!.key, thumbnail: await thumbnail() },
                    'POST',
                    token,
                  )
                  s.notify('Published to the Theme Store')
                  bump((v) => v + 1)
                })
            }}
          >
            Publish current theme
          </button>
        </div>
      ) : (
        <details>
          <summary>Sign in to publish and manage themes</summary>
          <form
            className="row"
            onSubmit={(e) => {
              e.preventDefault()
              const fields = Object.fromEntries(new FormData(e.currentTarget))
              void s.run(async () =>
                login(await api<Session>('store/auth/' + (register ? 'register' : 'login'), fields)),
              )
            }}
          >
            <input required name="username" autoComplete="username" placeholder="Username" />
            <input
              required
              name="password"
              type="password"
              autoComplete={register ? 'new-password' : 'current-password'}
              placeholder="Password"
            />
            <button className="primary">{register ? 'Register' : 'Sign in'}</button>
            <button type="button" onClick={() => toggle(!register)}>
              {register ? 'Use account' : 'Create account'}
            </button>
          </form>
        </details>
      )}
      <div className="row my-4">
        <input placeholder="Search the Theme Store" value={q} onChange={(e) => search(e.target.value)} />
        <select value={category} onChange={(e) => filter(e.target.value)}>
          <option value="">All categories</option>
          {catalog.categories.map((x) => (
            <option key={x}>{x}</option>
          ))}
        </select>
      </div>
      {error ? (
        <p role="alert">
          {error} <button onClick={() => bump((v) => v + 1)}>Retry</button>
        </p>
      ) : loading ? (
        <p>Fetching themes…</p>
      ) : !catalog.themes.length ? (
        <p>No matching themes.</p>
      ) : (
        <div className="grid grid-cols-2 gap-4">
          {catalog.themes.map((t) => (
            <article key={t.id}>
              {t.thumbnailUrl && (
                <img
                  alt=""
                  loading="lazy"
                  src={'/api/store/thumbnail?path=' + encodeURIComponent(t.thumbnailUrl)}
                />
              )}
              <h3>{t.name}</h3>
              <p>
                {t.author} · v{t.version} · r{t.revision}
              </p>
              <details>
                <summary>{t.category}</summary>
                <p>{t.description}</p>
              </details>
              <div className="row">
                <button
                  className="primary"
                  onClick={() =>
                    void s.run(async () => {
                      await s.save()
                      const pack = await api<Pack>('store/download', t)
                      s.activate(pack)
                      await s.refresh()
                    })
                  }
                >
                  Download and edit
                </button>
                {t.isOwner && token && (
                  <button
                    className="danger"
                    onClick={() => {
                      if (
                        confirm(
                          'Permanently remove ' + t.name + ' from the public store? The ID cannot be reused.',
                        )
                      )
                        void s.run(async () => {
                          await api('store/' + encodeURIComponent(t.id), undefined, 'DELETE', token)
                          bump((v) => v + 1)
                        })
                    }}
                  >
                    Delete from store
                  </button>
                )}
              </div>
            </article>
          ))}
        </div>
      )}
    </>
  )
}
