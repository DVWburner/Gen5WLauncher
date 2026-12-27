import { useEffect, useRef, useState } from 'react'
import { Download, FolderOpen, Plus, X, Trash2 } from 'lucide-react'
import { api, dataURL, download, response, importFiles, type Pack } from './api.ts'
import { type Studio } from './useStudio.ts'
import { buildNode, composites, find, layouts, validate } from './tree.ts'
import c from './presets.ts'
import { captureThumbnail } from './preview/index.tsx'
import { defaults } from './preview/telemetry.ts'
import authoringTemplate from './authoring.md?raw'
import news from '../../CHANGELOG.md?raw'
import { Store } from './Store.tsx'

const authoring = authoringTemplate.replaceAll('@STUDIO_VERSION@', c.studioVersion)

type Props = { s: Studio }
async function thumbnail() {
  const canvas = document.querySelector<HTMLElement>('[data-preview]')
  if (!canvas) throw Error('Open a theme before capturing a preview.')
  return dataURL(await captureThumbnail(canvas))
}
function NewTheme({ s }: Props) {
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
          if (!clone) await s.save()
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
          const result = await api<Pack>('packs', data)
          s.activate(result)
          await s.refresh()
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
      <button className="primary mt-4">Create theme</button>
    </form>
  )
}
function Library({ s }: Props) {
  const [query, search] = useState('')
  const recent = localStorage.getItem('recentList')?.split(',') ?? []
  const [recentOnly, showRecent] = useState(false)
  function load(files: FileList | null) {
    if (!files?.length) return
    const items = Array.from(files)
    void s.run(async () => {
      await s.save()
      s.activate(await importFiles(items))
      await s.refresh()
    })
  }
  return (
    <>
      <div className="row wrap">
        <button className="primary" onClick={() => s.open('new')}>
          <Plus />
          New theme
        </button>
        <label className="button">
          <Download />
          Import ZIP
          <input
            hidden
            type="file"
            accept=".zip"
            onChange={(e) => {
              load(e.target.files)
              e.target.value = ''
            }}
          />
        </label>
        <label className="button">
          <FolderOpen />
          Open folder
          <input
            hidden
            type="file"
            multiple
            {...{ webkitdirectory: '' }}
            onChange={(e) => {
              load(e.target.files)
              e.target.value = ''
            }}
          />
        </label>
      </div>
      <p>Open a ThemePack ZIP or a folder containing layout.json. Studio saves a local copy.</p>
      <div className="row">
        <input placeholder="Filter local themes" value={query} onChange={(e) => search(e.target.value)} />
        <button className={recentOnly ? 'active' : ''} onClick={() => showRecent(!recentOnly)}>
          Recent
        </button>
      </div>
      {(recentOnly ? recent.flatMap((key) => s.entries.filter((e) => e.key === key)) : s.entries)
        .filter((x) => x.name.toLowerCase().includes(query.toLowerCase()))
        .map((e) => (
          <div key={e.key} className="row border-b border-slate-700 py-2">
            <button
              className="grow justify-start"
              onClick={() =>
                void s.run(async () => {
                  await s.save()
                  await s.load(e.key)
                })
              }
            >
              {e.name} <small>{e.key === s.pack?.key ? 'Current' : e.id}</small>
            </button>
            <button
              aria-label={'Remove ' + e.name}
              disabled={e.key === s.pack?.key}
              onClick={() => {
                if (confirm('Remove ' + e.name + ' from your library?'))
                  void s.run(async () => {
                    await api('packs/' + e.key, undefined, 'DELETE')
                    await s.refresh()
                  })
              }}
            >
              <Trash2 />
            </button>
          </div>
        ))}
    </>
  )
}
async function writeUSB(files: Record<string, Uint8Array>, root: FileSystemDirectoryHandle) {
  for (const [name, data] of Object.entries(files)) {
    const parts = name.split('/')
    if (parts.some((p) => !p || p === '.' || p === '..' || p.includes('\\'))) throw Error('Invalid USB path')
    const filename = parts.pop()!
    let dir = root
    for (const part of parts) dir = await dir.getDirectoryHandle(part, { create: true })
    const handle = await dir.getFileHandle(filename, { create: true })
    const stream = await handle.createWritable()
    await stream.write(Uint8Array.from(data))
    await stream.close()
  }
}
function Export({ s }: Props) {
  const activeKey = s.pack!.key
  const [selected, choose] = useState([activeKey])
  const [previewKey, setPreviewKey] = useState<string>()
  const preview = previewKey !== undefined
  const keys = preview ? [previewKey] : selected
  const [installer, include] = useState(false)
  const canExport = keys.length > 0 || installer
  const [custom, set] = useState<File>()
  const picker = (
    window as Window & { showDirectoryPicker?: (o: { mode: string }) => Promise<FileSystemDirectoryHandle> }
  ).showDirectoryPicker
  const theme = s.theme!
  function release(folder = false) {
    void s.run(async () => {
      const revision = await s.save()
      const result = await response(
        'packs/' + s.pack!.key + (folder ? '/folder?revision=' + revision : '/export'),
        folder ? undefined : { revision, thumbnail: await thumbnail() },
      )
      download(await result.blob(), result.headers.get('content-disposition')?.split('"')[1] || 'theme.zip')
      s.open(undefined)
    })
  }
  function usb(direct = false) {
    void s.run(async () => {
      const dir = direct && picker ? await picker.call(window, { mode: 'readwrite' }) : undefined
      if (dir && installer) {
        const config = await dir.getFileHandle('NEMESIS.data').catch((e) => {
          if (e.name !== 'NotFoundError') throw e
        })
        if (
          config &&
          !/^path=packages\/gen5w\.launcher\.zip\s*$/m.test(await (await config.getFile()).text())
        )
          throw Error('This drive already contains a different NEMESIS installer. Select another folder.')
      }
      if (
        dir &&
        !confirm(
          'Write the selected files to ' +
            dir.name +
            '? Existing files with the same paths will be replaced.',
        )
      )
        return
      const revision = await s.save()
      const r = await response('packs/usb', {
        active: s.pack!.key,
        revision,
        keys,
        preview,
        installer,
        installerZip: installer && custom ? await dataURL(custom) : undefined,
      })
      if (dir) {
        const { unzipSync } = await import('fflate')
        await writeUSB(unzipSync(new Uint8Array(await r.arrayBuffer())), dir)
        s.notify('Wrote USB files to ' + dir.name)
      } else download(await r.blob(), 'Gen5WLauncher-USB.zip')
      s.open(undefined)
    })
  }
  return (
    <>
      <h3>
        {theme.name} · v{theme.version} · r{theme.revision}
      </h3>
      <p>ThemePack includes a preview and referenced assets. Workspace keeps unused files too.</p>
      <div className="row wrap">
        <button className="primary" onClick={() => release()}>
          <Download />
          ThemePack ZIP
        </button>
        <button onClick={() => release(true)}>Workspace ZIP</button>
        <button onClick={() => download(new Blob([JSON.stringify(theme, null, 2)]), 'layout.json')}>
          layout.json
        </button>
      </div>
      <hr />
      <h3>USB export</h3>
      <fieldset className="usb-layout">
        <legend className="sr-only">USB folder layout</legend>
        <label>
          <input
            type="radio"
            name="usb-layout"
            checked={!preview}
            onChange={() => setPreviewKey(undefined)}
          />
          <span>
            <strong>Theme folders</strong>
            One or more themes
          </span>
          <code>Gen5WLauncher/packs/&lt;id&gt;/</code>
        </label>
        <label>
          <input
            type="radio"
            name="usb-layout"
            checked={preview}
            onChange={() =>
              setPreviewKey(selected.includes(activeKey) ? activeKey : (selected[0] ?? activeKey))
            }
          />
          <span>
            <strong>Preview folder</strong>
            One theme for live preview
          </span>
          <code>Gen5WLauncher/pack/</code>
        </label>
      </fieldset>
      <fieldset className="usb-themes">
        <legend>{preview ? 'Choose one theme' : `Themes · ${keys.length} selected`}</legend>
        <div>
          {s.entries.map(({ key, name }) => (
            <label key={key}>
              <input
                type={preview ? 'radio' : 'checkbox'}
                name="usb-theme"
                checked={keys.includes(key)}
                onChange={(ev) => {
                  if (preview) setPreviewKey(key)
                  else choose(ev.target.checked ? [...selected, key] : selected.filter((k) => k !== key))
                }}
              />
              {name}
            </label>
          ))}
        </div>
      </fieldset>
      <label className="usb-installer">
        <input type="checkbox" checked={installer} onChange={(e) => include(e.target.checked)} />
        Include NEMESIS launcher installer
      </label>
      {installer && (
        <label>
          Optional custom installer ZIP
          <input type="file" accept=".zip" onChange={(e) => set(e.target.files?.[0])} />
        </label>
      )}
      <p>
        {canExport
          ? 'Extract or write to the USB drive root. Matching files will be replaced.'
          : 'Select a theme or include the launcher installer to export.'}
      </p>
      <div className="row wrap">
        <button disabled={!canExport} onClick={() => usb()}>
          Download USB ZIP
        </button>
        {picker && (
          <button className="primary" disabled={!canExport} onClick={() => usb(true)}>
            Write to folder…
          </button>
        )}
      </div>
    </>
  )
}
function Media({ s }: Props) {
  const [mode, change] = useState('raw')
  const [filter, search] = useState('')
  const pack = s.pack!
  function apply(path: string, target: string, fps = 16) {
    s.edit((t) => {
      const node = find(t.root, s.node!.id)!
      if (target === 'wallpaper') {
        if (path.startsWith('anim/'))
          Object.assign(t.background, { type: 'animated_frames', framesDir: path, fps })
        else if (path.endsWith('.gif')) Object.assign(t.background, { type: 'animated_gif', gifAsset: path })
        else Object.assign(t.background, { type: 'bitmap', bitmapAsset: path })
      } else if (target === 'card') {
        node.style ??= {}
        if (path.startsWith('anim/') || path.endsWith('.gif'))
          Object.assign(node.style, { bgAnimAsset: path, bgAnimFps: fps })
        else node.style.bgBitmapAsset = path
      } else if (target === 'font') {
        node.style ??= {}
        node.style.fontFamily = path
      } else {
        node.icon = path
        if (!path.endsWith('.svg')) node.bitmapAsset = path
        else delete node.bitmapAsset
      }
    })
    s.open(undefined)
  }
  return (
    <>
      <form
        onSubmit={(e) => {
          e.preventDefault()
          const data = new FormData(e.currentTarget)
          const file = data.get('file') as File
          void s.run(async () => {
            const result = await api<{ path: string; assets: string[] }>('packs/' + pack.key + '/asset', {
              ...Object.fromEntries(data),
              file: undefined,
              name: file.name,
              data: await dataURL(file),
              mode,
              ...Object.fromEntries(
                ['width', 'height', 'fps', 'quality', 'maxFrames']
                  .filter((k) => data.has(k))
                  .map((k) => [k, Number(data.get(k))]),
              ),
            })
            s.setPack({ ...pack, assets: result.assets })
            if (mode === 'wallpaper' || mode === 'frames')
              apply(result.path, 'wallpaper', Number(data.get('fps')) || 16)
            else {
              search(result.path)
              s.notify('Added ' + result.path)
            }
          })
        }}
      >
        <div className="row">
          <select aria-label="Import mode" value={mode} onChange={(e) => change(e.target.value)}>
            <option value="raw">Original image, SVG or font</option>
            <option value="image">Resize image</option>
            <option value="wallpaper">Set wallpaper</option>
            <option value="frames">GIF or video to frames</option>
          </select>
          <input required type="file" name="file" />
        </div>
        {mode !== 'raw' && (
          <div key={mode} className="row">
            {Object.entries(
              mode === 'frames'
                ? { width: 960, height: 360, fps: 16, quality: 82, maxFrames: 96 }
                : mode === 'image'
                  ? { width: 960 }
                  : { width: 1920, height: 720, quality: 88 },
            ).map(([key, val]) => (
              <label key={key}>
                {key}
                <input name={key} required min="1" type="number" defaultValue={val} />
              </label>
            ))}
          </div>
        )}
        {mode === 'frames' && <p>Video conversion uses FFmpeg from your PATH.</p>}
        <div className="row my-3">
          <button className="primary">Import asset</button>
          <button
            type="button"
            onClick={() => {
              if (confirm('Save this theme and permanently delete its unused assets?'))
                void s.run(async () => {
                  const revision = await s.save()
                  const r = await api<{ deleted: number }>('packs/' + pack.key + '/clean', { revision })
                  await s.load(pack.key)
                  s.notify('Removed ' + r.deleted + ' unused files.')
                })
            }}
          >
            Clean unused files
          </button>
        </div>
      </form>
      <input placeholder="Search assets" value={filter} onChange={(e) => search(e.target.value)} />
      <div className="grid grid-cols-3 gap-2 mt-3">
        {pack.assets
          .filter(
            (path) =>
              path.toLowerCase().includes(filter.toLowerCase()) &&
              (!path.startsWith('anim/') || path.endsWith('frames.json')) &&
              !path.endsWith('layout.json'),
          )
          .map((path) => {
            const font = /\.(otf|ttf)$/i.test(path)
            const value = path.replace(/\/frames.json$/, '')
            return (
              <article key={path} className="min-w-0">
                {!font && !path.endsWith('.json') && (
                  <img
                    loading="lazy"
                    className="object-contain h-16 mx-auto"
                    alt=""
                    src={'/api/packs/' + pack.key + '/asset?path=' + encodeURIComponent(path)}
                  />
                )}
                <p className="truncate" title={path}>
                  {value}
                </p>
                <div className="row wrap">
                  {(font
                    ? ['font']
                    : value.startsWith('anim/')
                      ? ['wallpaper', 'card']
                      : ['icon', 'wallpaper', 'card']
                  ).map((k) => (
                    <button key={k} onClick={() => apply(value, k)}>
                      {k}
                    </button>
                  ))}
                </div>
              </article>
            )
          })}
      </div>
    </>
  )
}
function TextDialog({ s }: Props) {
  const [include, toggle] = useState(false)
  const ref = useRef<HTMLTextAreaElement>(null)
  const editing = s.dialog === 'json'
  const json = JSON.stringify(s.theme, null, 2)
  const text = editing
    ? json
    : s.dialog === 'news'
      ? news
      : authoring + (include ? '\n\n## Current layout.json\n' + json : '')
  return (
    <>
      {s.dialog === 'ai' && (
        <label>
          <input type="checkbox" checked={include} onChange={(e) => toggle(e.target.checked)} />
          Include current theme JSON
        </label>
      )}
      <textarea
        key={String(include)}
        ref={ref}
        spellCheck={false}
        readOnly={!editing}
        defaultValue={text}
        aria-label="Document"
      />
      <div className="row">
        {editing && (
          <button
            className="primary"
            onClick={() =>
              void s.run(async () => {
                const checked = await api<{ layout: Pack['layout'] }>('packs/validate', {
                  layout: JSON.parse(ref.current!.value),
                })
                const theme = validate(checked.layout)
                s.commit(theme, theme.root.id)
                s.open(undefined)
              })
            }
          >
            Apply JSON
          </button>
        )}
        <button
          onClick={() =>
            void s.run(async () => {
              await navigator.clipboard.writeText(ref.current!.value)
              s.notify('Copied to clipboard')
            })
          }
        >
          Copy
        </button>
        <button
          onClick={() =>
            download(
              new Blob([ref.current!.value]),
              editing ? 'layout.json' : s.dialog === 'news' ? 'CHANGELOG.md' : 'Gen5W-AI-Context.md',
            )
          }
        >
          Download
        </button>
      </div>
    </>
  )
}
function Simulation({ s }: Props) {
  const [q, search] = useState('')
  return (
    <>
      <div className="row">
        <input value={q} placeholder="Filter sensors" onChange={(e) => search(e.target.value)} />
        <button onClick={() => s.sensors({})}>Reset</button>
      </div>
      <p>
        Simulate readings locally. Use 1 for on and 0 for off. Enter temperatures in °C and speed in km/h.
      </p>
      <div className="grid grid-cols-2 gap-x-5">
        {c.telemetrySensors
          .filter((x) => !x.isHeader && x.dropdownLabel.toLowerCase().includes(q.toLowerCase()))
          .map((x) => (
            <label key={x.key}>
              {x.display}
              <input
                value={s.telemetry[x.key] ?? defaults[x.key] ?? ''}
                placeholder={x.key}
                title={x.key}
                onChange={(e) => s.sensors({ ...s.telemetry, [x.key]: e.target.value })}
              />
            </label>
          ))}
      </div>
    </>
  )
}
const titles = {
  library: 'Open theme',
  new: 'New theme',
  saveAs: 'Save a copy',
  add: 'Insert layer',
  assets: 'Assets',
  export: 'Export',
  store: 'Theme Store',
  ai: 'AI authoring context',
  json: 'Edit layout.json',
  news: 'Release notes',
  simulation: 'Simulate vehicle data',
}
export function Dialogs({ s }: Props) {
  const ref = useRef<HTMLDialogElement>(null)
  const d = s.dialog
  useEffect(() => {
    if (d) ref.current?.showModal()
  }, [d])
  if (!d) return null
  return (
    <dialog
      key={d}
      ref={ref}
      onCancel={(e) => {
        e.preventDefault()
        if (!s.busy) s.open(undefined)
      }}
      className={['library', 'export', 'new', 'saveAs'].includes(d) ? 'compact' : ''}
    >
      <header className="row">
        <h2>{titles[d]}</h2>
        <button disabled={s.busy} className="ml-auto" aria-label="Close" onClick={() => s.open(undefined)}>
          <X />
        </button>
      </header>
      {s.error && <p role="alert">{s.error}</p>}
      {s.notice && <p role="status">{s.notice}</p>}
      {s.busy && <progress />}
      <fieldset disabled={s.busy}>
        {d === 'library' ? (
          <Library s={s} />
        ) : d === 'new' || d === 'saveAs' ? (
          <NewTheme s={s} />
        ) : d === 'export' ? (
          <Export s={s} />
        ) : d === 'assets' ? (
          <Media s={s} />
        ) : d === 'simulation' ? (
          <Simulation s={s} />
        ) : d === 'store' ? (
          <Store s={s} thumbnail={thumbnail} />
        ) : d === 'add' ? (
          Object.entries({ Panels: layouts, Components: composites, Widgets: c.widgetKinds }).map(
            ([label, options]) => (
              <section key={label}>
                <h3>{label}</h3>
                <div className="grid grid-cols-3 gap-2">
                  {options.map((k) => (
                    <button key={k} onClick={() => s.add(buildNode(k))}>
                      {k.replaceAll('_', ' ')}
                    </button>
                  ))}
                </div>
              </section>
            ),
          )
        ) : (
          <TextDialog s={s} />
        )}
      </fieldset>
    </dialog>
  )
}
