import { useEffect, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { HashRouter, NavLink, useLocation } from 'react-router'
import {
  Activity,
  ChevronDown,
  ChevronRight,
  ChevronUp,
  CodeXml,
  Copy,
  FilePlus2,
  FolderOpen,
  GalleryVerticalEnd,
  Image,
  Layers,
  LayoutGrid,
  Maximize2,
  Minimize2,
  Minus,
  MousePointer2,
  PanelTop,
  Play,
  Plus,
  Redo2,
  Save,
  SlidersHorizontal,
  Sparkles,
  Store,
  Trash2,
  Type,
  Undo2,
  Upload,
  X,
} from 'lucide-react'
import catalog from './presets.ts'
import { Dialogs, Welcome } from './Dialogs.tsx'
import { SettingsButton } from './dialogs/Settings.tsx'
import { Inspector } from './Inspector.tsx'
import { pageTarget } from './preview/layout.ts'
import { Preview } from './preview/index.tsx'
import type { LayoutNode } from '../shared/model.ts'
import { find, move, parent, searchTree, setBounds, walk } from './tree.ts'
import { useStudio, type Studio } from './useStudio.ts'
import './studio.css'

function Branch({ n, s, depth = 0, filter }: { n: LayoutNode; s: Studio; depth?: number; filter: string }) {
  const [expanded, expand] = useState(depth < 2)
  const panel = !!n.layout,
    selected = s.node === n
  const icon = panel ? (
    <LayoutGrid />
  ) : n.kind === 'text' ? (
    <Type />
  ) : n.kind === 'image' ? (
    <Image />
  ) : (
    <PanelTop />
  )
  const title = n.pageTitle || n.title || n.id
  const matches = (item: LayoutNode) =>
    [item.id, item.title, item.kind, item.layout, item.pageTitle].some((v) =>
      v?.toLowerCase().includes(filter),
    )
  const open = expanded || !!filter
  useEffect(() => {
    if (panel && s.node && find(n, s.node.id) && !selected) expand(true)
  }, [s.node?.id])
  if (filter && !searchTree(n, matches)) return null
  return (
    <div>
      <div
        className={'layer ' + (selected ? 'chosen' : '')}
        draggable={depth > 0}
        style={{ paddingLeft: 8 + depth * 13 }}
        onDragStart={(e) => e.dataTransfer.setData('text/layer', n.id)}
        onDragOver={(e) => {
          if (panel) e.preventDefault()
        }}
        onDrop={(e) => {
          const id = e.dataTransfer.getData('text/layer')
          if (id && panel) {
            e.preventDefault()
            e.stopPropagation()
            s.edit((t) => move(t.root, id, n.id))
            expand(true)
          }
        }}
      >
        {panel ? (
          <button aria-label={'Toggle ' + n.id} onClick={() => expand(!expanded)}>
            {open ? <ChevronDown /> : <ChevronRight />}
          </button>
        ) : (
          <span className="w-5 shrink-0" />
        )}
        <button title={n.id} className="flex-1 min-w-0 justify-start" onClick={() => s.select(n.id)}>
          {icon}
          <span className="truncate">{title}</span>
        </button>
      </div>
      {open &&
        n.children?.map((child) => (
          <Branch key={child.id} n={child} s={s} depth={depth + 1} filter={filter} />
        ))}
    </div>
  )
}
function LayersPanel({ s }: { s: Studio }) {
  const [query, search] = useState('')
  return (
    <aside className="left">
      <div className="row heading">
        <Layers />
        Layers
        <button className="ml-auto" title="Insert layer" onClick={() => s.open('add')}>
          <Plus />
          Add
        </button>
      </div>
      <div className="px-3 pb-2">
        <input
          placeholder="Find a layer"
          value={query}
          onChange={(e) => search(e.target.value.toLowerCase())}
        />
      </div>
      <div className="grow overflow-auto">
        <Branch n={s.theme!.root} s={s} filter={query} />
      </div>
      <div className="row tools">
        {(
          [
            ['up', ChevronUp],
            ['down', ChevronDown],
            ['duplicate', Copy],
            ['remove', Trash2],
          ] as const
        ).map(([name, Icon]) => (
          <button
            disabled={s.node === s.theme!.root}
            key={name}
            title={name}
            aria-label={name}
            onClick={() => s.command(name)}
          >
            <Icon />
          </button>
        ))}
      </div>
    </aside>
  )
}
function Stage({ s }: { s: Studio }) {
  const t = s.theme!,
    n = s.node!
  const [zoom, scale] = useState(100)
  const full = useLocation().pathname === '/preview'
  const pagers = walk(t.root).filter((x) => x.layout === 'pager')
  const p = parent(t.root, n.id)
  function onPage(id: string, page: number) {
    s.setPages((prev) => ({ ...prev, [id]: page }))
  }
  function action(a: Record<string, unknown>) {
    const cmd = String(a.cmd ?? '')
    if (a.type === 'goto_page') {
      const target = pageTarget(pagers, s.pages, cmd)
      if (target) onPage(...target)
    }
    s.notify('Simulation · ' + [a.type, cmd, a.package].filter(Boolean).join(' / '))
  }
  return (
    <section className="stage">
      <div className="row toolbar">
        <button
          className={!s.simulate && !full ? 'active' : ''}
          onClick={() => s.play(false)}
          disabled={full}
        >
          <MousePointer2 />
          Edit
        </button>
        <button className={s.simulate || full ? 'active' : ''} onClick={() => s.play(true)}>
          <Play />
          Simulate
        </button>
        <button title="Simulate vehicle data" onClick={() => s.open('simulation')}>
          <Activity />
          <span className="optional">Sensors</span>
        </button>
        <div className="grow" />
        <button aria-label="Zoom out" onClick={() => scale(Math.max(50, zoom - 25))}>
          <Minus />
        </button>
        <button title="Fit to canvas" onClick={() => scale(100)}>
          {zoom}%
        </button>
        <button aria-label="Zoom in" onClick={() => scale(Math.min(300, zoom + 25))}>
          <Plus />
        </button>
        <NavLink to={full ? '/' : '/preview'} title={full ? 'Exit preview' : 'Full preview'}>
          {full ? <Minimize2 /> : <Maximize2 />}
        </NavLink>
      </div>
      <div className="board">
        <div className="artboard" style={{ width: zoom + '%' }}>
          <div className="row caption">
            <span className="truncate">{t.name}</span>
            {s.android?.phase === 'running' && (
              <span className="text-sky-400" title="Edits are sent to the Android emulator">
                Android preview
              </span>
            )}
            <span className="ml-auto">
              {t.referenceWidth} × {t.referenceHeight}
            </span>
          </div>
          <Preview
            key={s.pack!.key}
            packKey={s.android?.phase === 'running' ? s.pack!.key : undefined}
            notify={s.notify}
            theme={t}
            assets={s.pack!.assets}
            asset={(path) =>
              '/api/packs/' +
              s.pack!.key +
              '/asset?path=' +
              encodeURIComponent(path) +
              '&v=' +
              s.pack!.assets.length
            }
            selected={n === t.root ? '' : n.id}
            onSelect={s.select}
            onBounds={(id, bounds) => s.edit((theme) => setBounds(theme, id, bounds), id)}
            simulate={s.simulate || full}
            telemetry={s.telemetry}
            pages={s.pages}
            onPage={onPage}
            onAction={action}
          />
        </div>
      </div>
      {pagers.map((pager) => (
        <div key={pager.id} className="row tabs">
          {pager.children?.map((page, i) => (
            <button
              key={page.id}
              className={(s.pages[pager.id] ?? 0) === i ? 'active' : ''}
              onClick={() => {
                onPage(pager.id, i)
                if (!s.simulate && !full) s.select(page.id)
              }}
            >
              {page.pageTitle || page.id}
            </button>
          ))}
        </div>
      ))}
      <div className="row status">
        {p && <button onClick={() => s.select(p.id)}>{p.id}</button>}
        <span className="truncate">
          {p ? ' / ' : ''}
          {n.id}
        </span>
        <span className="ml-auto">{n.bounds?.join(' · ') || n.layout || n.kind}</span>
      </div>
    </section>
  )
}
function App() {
  const s = useStudio()
  const full = useLocation().pathname === '/preview'
  return (
    <div
      className={'app ' + (full ? 'wide' : '')}
      onDragOver={(e) => {
        if (e.dataTransfer.types.includes('Files')) e.preventDefault()
      }}
      onDrop={(e) => {
        e.preventDefault()
        if (s.dialog === 'welcome') return
        const files = Array.from(e.dataTransfer.files)
        if (files.length) void s.switchProject(() => s.importProjects(files))
      }}
    >
      {(!s.desktop || s.theme) && (
        <header className="row top" inert={s.switching}>
          <div className="brand">
            <GalleryVerticalEnd />
            Gen5W <span>Studio</span>
          </div>
          <button title="Open project" onClick={() => s.open(s.desktop ? 'welcome' : 'library')}>
            <FolderOpen />
            Open
          </button>
          <button title="New theme" onClick={() => s.open('new')}>
            <FilePlus2 />
            New
          </button>
          <button
            disabled={!s.theme || s.busy || s.conflict}
            onClick={() =>
              void s.run(async () => {
                await s.save()
                s.notify('Saved locally')
              })
            }
            title="Save locally"
          >
            <Save />
            Save{s.dirty ? ' *' : ''}
          </button>
          <button disabled={!s.theme} title="Save as" onClick={() => s.open('saveAs')}>
            <Copy />
            <span className="optional">Save as</span>
          </button>
          <button title="Undo" disabled={!s.canUndo} onClick={() => s.undo()}>
            <Undo2 />
          </button>
          <button title="Redo" disabled={!s.canRedo} onClick={() => s.undo(true)}>
            <Redo2 />
          </button>
          <div className="grow" />
          <button onClick={() => s.open('store')}>
            <Store />
            Theme Store
          </button>
          <button disabled={!s.pack} className="primary" onClick={() => s.open('export')}>
            <Upload />
            Export
          </button>
          {s.desktop && <SettingsButton s={s} />}
        </header>
      )}
      {s.busy && <progress />}
      {s.conflict && !s.dialog && (
        <div className="row" role="alert">
          The CLI updated this project. Autosave is paused to protect your edits.
          <button disabled={s.busy} onClick={() => s.open('saveAs')}>
            Save a copy
          </button>
          <button disabled={s.busy || s.refreshing} onClick={s.loadChanges}>
            Load CLI changes
          </button>
        </div>
      )}
      {s.error && !s.dialog && (
        <div className="row" role="alert">
          {s.error}
          <button onClick={() => s.fail('')}>
            <X />
          </button>
        </div>
      )}
      {s.notice && !s.dialog && (
        <div className="toast" role="status">
          {s.notice}
        </div>
      )}
      {s.theme && s.node && s.pack ? (
        <main inert={s.switching}>
          {!full && <LayersPanel s={s} />}
          <Stage s={s} />
          {!full && (
            <aside className="right">
              <div className="row heading">
                <SlidersHorizontal />
                Inspector
                <button className="ml-auto" title="Edit layout.json" onClick={() => s.open('json')}>
                  <CodeXml />
                </button>
              </div>
              <div className="row switch">
                <button className={!s.showTheme ? 'active' : ''} onClick={() => s.inspect(false)}>
                  Layer
                </button>
                <button className={s.showTheme ? 'active' : ''} onClick={() => s.inspect(true)}>
                  Theme
                </button>
                <button onClick={() => s.open('assets')}>
                  <Image />
                  Assets
                </button>
              </div>
              <Inspector
                theme={s.theme}
                node={s.node}
                assets={s.pack.assets}
                edit={s.edit}
                select={s.select}
                showTheme={s.showTheme}
              />
              <div className="row tools">
                <button onClick={() => s.open('ai')}>
                  <Sparkles />
                  AI context
                </button>
                <button onClick={() => s.open('news')}>v{catalog.studioVersion}</button>
              </div>
            </aside>
          )}
        </main>
      ) : s.desktop ? (
        <section className="welcome">
          <Welcome s={s} />
        </section>
      ) : (
        <div className="m-auto">
          {s.busy ? 'Loading themes…' : <button onClick={s.start}>Retry loading themes</button>}
        </div>
      )}
      <Dialogs s={s} />
    </div>
  )
}
createRoot(document.getElementById('root')!).render(
  <HashRouter>
    <App />
  </HashRouter>,
)
