import { useRef, useState } from 'react'
import { GalleryVerticalEnd, Store as StoreIcon, X } from 'lucide-react'
import { api, dataURL, download, type Pack } from './api.ts'
import type { Studio } from './useStudio.ts'
import { buildNode, composites, layouts, validate } from './tree.ts'
import { ActionPresets } from './dialogs/ActionPresets.tsx'
import { Assets } from './dialogs/Assets.tsx'
import { Export } from './dialogs/Export.tsx'
import { Library, NewTheme, ThemeActions } from './dialogs/Projects.tsx'
import { SettingsButton, StudioSettings } from './dialogs/Settings.tsx'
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

function CloseButton({ s }: Props) {
  return (
    <button disabled={s.busy} aria-label="Close" onClick={() => s.open(undefined)}>
      <X />
    </button>
  )
}

export function Welcome({ s }: Props) {
  return (
    <>
      <div className="row welcome-header">
        <div className="brand">
          <GalleryVerticalEnd /> Gen5W <span>Studio</span>
        </div>
        <button className="ml-auto" disabled={s.busy} onClick={() => s.open('store')}>
          <StoreIcon />
          Theme Store
        </button>
        <SettingsButton s={s} />
        {s.dialog === 'welcome' && <CloseButton s={s} />}
      </div>
      <fieldset disabled={s.busy} className="project-columns">
        <div className="project-actions">
          <h1>{titles.welcome}</h1>
          <p>Studio saves changes automatically in the folder you choose.</p>
          <ThemeActions s={s} />
        </div>
        {!!s.entries.length && <Library s={s} />}
      </fieldset>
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
  welcome: 'Open project',
  settings: 'Settings',
  library: 'Open theme',
  new: 'New theme',
  saveAs: 'Save a copy',
  add: 'Insert layer',
  actionPresets: 'Action presets',
  assets: 'Assets',
  export: 'Export',
  store: 'Theme Store',
  ai: 'AI authoring context',
  json: 'Edit layout.json',
  news: 'Release notes',
  simulation: 'Simulate vehicle data',
}
function showDialog(dialog: HTMLDialogElement | null) {
  if (!dialog) return
  dialog.showModal()
  return () => dialog.close()
}

export function Dialogs({ s }: Props) {
  const d = s.dialog
  if (!d) return null
  return (
    <dialog
      key={d}
      ref={showDialog}
      closedby="any"
      onCancel={(e) => {
        e.preventDefault()
        if (!s.busy) s.open(undefined)
      }}
      aria-label={titles[d]}
      className={d}
    >
      {d !== 'welcome' && (
        <header className="row justify-between">
          <h2>{titles[d]}</h2>
          <CloseButton s={s} />
        </header>
      )}
      {s.error && <p role="alert">{s.error}</p>}
      {s.notice && <p role="status">{s.notice}</p>}
      {s.busy && <progress />}
      <fieldset disabled={s.busy}>
        {d === 'welcome' ? (
          <Welcome s={s} />
        ) : d === 'settings' ? (
          <StudioSettings s={s} />
        ) : d === 'library' ? (
          <Library s={s} />
        ) : d === 'new' || d === 'saveAs' ? (
          <NewTheme s={s} />
        ) : d === 'export' ? (
          <Export s={s} thumbnail={thumbnail} />
        ) : d === 'actionPresets' ? (
          <ActionPresets s={s} />
        ) : d === 'assets' ? (
          <Assets s={s} />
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
