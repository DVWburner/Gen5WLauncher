import { useRef, useState } from 'react'
import { Car, Download, FolderOpen, Plus, Search, Trash2 } from 'lucide-react'
import { api, type Pack } from '../api.ts'
import c from '../presets.ts'
import { ProjectPreview } from '../preview/ProjectPreview.tsx'
import type { Studio } from '../useStudio.ts'

type Props = { s: Studio }

export function NewTheme({ s }: Props) {
  const [template, pick] = useState(s.dialog === 'saveAs' ? 5 : 3)
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault()
        const fields = new FormData(e.currentTarget)
        const name = String(fields.get('name')).trim()
        const clone = template === 5
        void s.run(async () => {
          if (!name) throw Error('Enter a theme name.')
          const layout = clone ? s.theme : c.templates[template]
          const data = {
            name,
            author: fields.get('author'),
            clone: clone ? s.pack?.key : undefined,
            starter: template === 4,
            layout: layout
              ? {
                  ...layout,
                  author: fields.get('author') || layout.author,
                  tokens: {
                    ...layout.tokens,
                    showSystemBar: fields.has('bar'),
                    speedUnit: fields.get('speed'),
                    tempUnit: fields.get('temp'),
                  },
                }
              : undefined,
          }
          await s.openProject(() => api<Pack>('packs', data), clone ? 'draft' : 'project')
        })
      }}
    >
      <label>
        Theme name
        <input autoFocus name="name" required defaultValue={template === 5 ? s.theme!.name + ' copy' : ''} />
      </label>
      <label>
        Author
        <input name="author" defaultValue={template === 5 ? s.theme!.author : ''} />
      </label>
      <label>
        Start from
        <select value={template} onChange={(e) => pick(Number(e.target.value))}>
          {[
            'Freeform',
            'Grid',
            'Multiple pages',
            'Freeform starter',
            'Obsidian Circuit EV',
            'Current theme',
          ].map((x, i) => (
            <option key={x} value={i} disabled={i === 5 && !s.theme}>
              {x}
            </option>
          ))}
        </select>
      </label>
      {template !== 4 && (
        <div className="row">
          <label>
            Speed
            <select name="speed" defaultValue={s.theme?.tokens.speedUnit}>
              <option>mph</option>
              <option>kmh</option>
            </select>
          </label>
          <label>
            Temperature
            <select name="temp" defaultValue={s.theme?.tokens.tempUnit}>
              <option>F</option>
              <option>C</option>
            </select>
          </label>
          <label>
            <input type="checkbox" defaultChecked={s.theme?.tokens.showSystemBar} name="bar" /> Show system
            bar
          </label>
        </div>
      )}
      {s.desktop && <p>Choose an empty folder next. Studio saves layout.json and assets there.</p>}
      <button className="primary mt-4">Create theme</button>
    </form>
  )
}

export function ThemeActions({ s }: Props) {
  const zip = useRef<HTMLInputElement>(null)
  const folders = useRef<HTMLInputElement>(null)
  function pickFiles(e: React.ChangeEvent<HTMLInputElement>) {
    if (!e.target.files?.length) return
    const items = Array.from(e.target.files)
    e.target.value = ''
    void s.switchProject(() => s.importProjects(items))
  }
  const create = (
    <button className="primary" onClick={() => s.open('new')}>
      <Plus />
      New theme
    </button>
  )
  const open = (
    <button className="col-span-2" onClick={() => void s.switchProject(s.openFolder)}>
      <FolderOpen />
      Open folder
    </button>
  )
  const imports = (
    <>
      <button onClick={() => zip.current?.click()}>
        <Download />
        Import ZIP
      </button>
      <input hidden ref={zip} type="file" accept=".zip" onChange={pickFiles} />
      <button onClick={() => folders.current?.click()}>
        <FolderOpen />
        {s.desktop ? 'Import folders' : 'Open folder'}
      </button>
      <input hidden ref={folders} type="file" multiple {...{ webkitdirectory: '' }} onChange={pickFiles} />
    </>
  )
  if (!s.desktop)
    return (
      <div className="row wrap">
        {create}
        {imports}
      </div>
    )
  return (
    <>
      <section>
        <h2>Create</h2>
        {create}
        <button onClick={() => void s.switchProject(s.createStarter)}>
          <Car />
          Start with template
        </button>
      </section>
      <section>
        <div>
          <h2>Open</h2>
          Edit a theme folder containing layout.json in place.
        </div>
        {open}
      </section>
      <section>
        <div>
          <h2>Import</h2>
          Copy themes into an empty folder.
        </div>
        {imports}
      </section>
    </>
  )
}

export function Library({ s }: Props) {
  const [query, search] = useState('')
  const [error, setError] = useState('')
  function report(error: unknown) {
    if (!s.desktop) throw error
    setError(error instanceof Error ? error.message : String(error))
  }

  const recent = localStorage.getItem('recentList')?.split(',') ?? []
  const [recentOnly, showRecent] = useState(false)
  const ordered = recent.flatMap((key) => s.entries.filter((e) => e.key === key))
  const entries = s.desktop
    ? [...ordered, ...s.entries.filter((e) => !recent.includes(e.key))]
    : recentOnly
      ? ordered
      : s.entries
  const filter = query.trim().toLowerCase()
  const matches = entries.filter(
    (e) => e.name.toLowerCase().includes(filter) || e.folder?.toLowerCase().includes(filter),
  )
  return (
    <div
      className="project-list"
      role={s.desktop ? 'region' : undefined}
      aria-label={s.desktop ? 'Recent projects' : undefined}
    >
      {!s.desktop && (
        <>
          <ThemeActions s={s} />
          <p>Open a ThemePack ZIP or a folder containing layout.json. Studio saves a local copy.</p>
        </>
      )}
      <div className="row">
        {s.desktop && (
          <h2>
            Recent projects <span className="project-count">{matches.length}</span>
          </h2>
        )}
        <div className="project-filter">
          {s.desktop && <Search aria-hidden="true" />}
          <input
            type="search"
            aria-label="Filter local themes"
            placeholder="Filter local themes"
            value={query}
            onChange={(e) => search(e.target.value)}
          />
        </div>
        {!s.desktop && (
          <button className={recentOnly ? 'active' : ''} onClick={() => showRecent(!recentOnly)}>
            Recent
          </button>
        )}
      </div>
      {error && !s.error && <p role="alert">{error}</p>}
      <ul className={s.desktop ? 'project-cards' : undefined}>
        {!matches.length && <li className="col-span-full py-2 text-slate-400">No matching themes.</li>}
        {matches.map((e) => (
          <li key={e.key} className={s.desktop ? 'project-card' : 'row'}>
            <button
              className="project-open min-w-0 grow"
              title={e.name}
              aria-current={e.key === s.pack?.key}
              onClick={() => {
                if (e.key === s.pack?.key) return s.open(undefined)
                setError('')
                void s.switchProject(async () => {
                  await s.save()
                  await s.load(e.key).catch(report)
                })
              }}
            >
              {s.desktop && (
                <ProjectPreview
                  projectKey={e.key}
                  activeTheme={e.key === s.pack?.key ? s.theme : undefined}
                  activeAssets={e.key === s.pack?.key ? s.pack.assets : undefined}
                />
              )}
              <span className="project-meta">
                <span className="truncate">{e.name}</span>
                <small className="truncate" title={e.folder}>
                  <bdi dir="ltr">{e.folder ?? e.id}</bdi>
                </small>
              </span>
              {e.key === s.pack?.key && <span className="project-current">Current</span>}
            </button>
            {s.desktop && (
              <button
                className="project-folder"
                title="Open in file manager"
                aria-label={'Open folder for ' + e.name}
                onClick={() => {
                  setError('')
                  void s.run(() => api('packs/' + e.key + '/open-folder', {}).catch(report))
                }}
              >
                <FolderOpen />
              </button>
            )}
            <button
              className="project-remove"
              title={s.desktop ? 'Remove from recent projects' : 'Remove from library'}
              aria-label={'Remove ' + e.name}
              disabled={!s.desktop && e.key === s.pack?.key}
              onClick={() => {
                if (
                  confirm(
                    'Remove ' +
                      e.name +
                      ' from your library?' +
                      (s.desktop ? ' The folder and files will stay on disk.' : ''),
                  )
                ) {
                  setError('')
                  void s.switchProject(() => s.forget(e.key))
                }
              }}
            >
              <Trash2 />
            </button>
          </li>
        ))}
      </ul>
    </div>
  )
}
