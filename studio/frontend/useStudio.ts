import { useEffect, useRef, useState } from 'react'
import { produce } from 'immer'
import { api, type Entry, type Pack } from './api.ts'
import type { Theme, LayoutNode } from '../shared/model.ts'
import { useProjectUpdates } from './useProjectUpdates.ts'
import { remapPages, find, insert, move, parent, reveal, validate, copyNode } from './tree.ts'

type Dialog =
  | 'welcome'
  | 'settings'
  | 'library'
  | 'new'
  | 'add'
  | 'export'
  | 'assets'
  | 'store'
  | 'json'
  | 'ai'
  | 'news'
  | 'simulation'
  | 'saveAs'
type Snapshot = { theme: Theme; id: string }
type Activity = 'working' | 'switching'
export type Studio = ReturnType<typeof useStudio>
export function useStudio() {
  const [desktop, setDesktop] = useState(false)
  const [pack, setPack] = useState<Pack>()
  const [conflict, setConflict] = useState<Pack>()
  const [entries, list] = useState<Entry[]>([])
  const [current, set] = useState<Snapshot>()
  const [dialog, open] = useState<Dialog>()
  const pauseAutosave = dialog !== undefined && dialog !== 'welcome' && dialog !== 'settings'
  const [notice, notify] = useState('')
  const [error, fail] = useState('')
  const [activity, lock] = useState<Activity>()
  const busy = activity !== undefined
  const [pages, setPages] = useState<Record<string, number>>({})
  const [simulate, play] = useState(false)
  const [telemetry, sensors] = useState<Record<string, string>>({})
  const [showTheme, inspect] = useState(false)
  const history = useRef<{ past: Snapshot[]; future: Snapshot[] }>({ past: [], future: [] })
  const running = useRef(false)
  const theme = current?.theme
  const dirty = theme !== pack?.layout
  const node = theme && (find(theme.root, current!.id) || theme.root)
  function applyUpdate(next: Pack) {
    if (!current || pack?.key !== next.key) return
    const { layout } = next
    commit(layout, find(layout.root, current.id) ? current.id : layout.root.id)
    setPack(next)
    setConflict(undefined)
    list((items) => items.map((e) => (e.key === next.key ? { ...e, id: layout.id, name: layout.name } : e)))
    notify('Updated from CLI')
  }
  const refreshing = useProjectUpdates(
    desktop ? pack?.key : undefined,
    busy || dialog === 'json',
    (next) => {
      if (!pack || next.key !== pack.key) return
      const layoutChanged = next.revision !== pack.revision
      if (layoutChanged && !dirty) return applyUpdate(next)
      // An upload can replace a built-in icon without changing the asset list or layout revision.
      setPack({ ...pack, assets: next.assets })
      setConflict(layoutChanged ? next : undefined)
    },
    fail,
  )
  function activate(next: Pack) {
    setConflict(undefined)
    const previous = localStorage.getItem('recentList')?.split(',') ?? []
    localStorage.setItem(
      'recentList',
      [next.key, ...previous.filter((k) => k !== next.key)].slice(0, 12).join(','),
    )
    if (!desktop) localStorage.setItem('recent', next.key)
    setPack(next)
    set({ id: next.layout.root.id, theme: next.layout })
    history.current = { past: [], future: [] }
    setPages({})
    play(false)
    open(undefined)
    inspect(false)
  }
  async function run(task: () => Promise<unknown>, activity: Activity = 'working') {
    if (running.current) return
    running.current = true
    lock(activity)
    fail('')
    notify('')
    try {
      await task()
    } catch (e) {
      if (e instanceof DOMException && e.name === 'AbortError') return
      fail(e instanceof Error ? e.message : String(e))
    } finally {
      running.current = false
      lock(undefined)
    }
  }
  async function refresh() {
    const items = await api<Entry[]>('packs')
    list(items)
    return items
  }
  async function load(key: string) {
    activate(await api<Pack>('packs/' + encodeURIComponent(key)))
  }
  async function forget(key: string) {
    if (pack?.key === key) await save()
    await api('packs/' + key, undefined, 'DELETE')
    localStorage.setItem(
      'recentList',
      (localStorage.getItem('recentList') ?? '')
        .split(',')
        .filter((k) => k !== key)
        .join(','),
    )
    if (pack?.key === key) {
      open(undefined)
      setPack(undefined)
      setConflict(undefined)
      set(undefined)
      localStorage.removeItem('recent')
      history.current = { past: [], future: [] }
    }
    await refresh()
  }
  async function createStarter() {
    await save()
    activate(await api<Pack>('packs', { starter: true }))
    await refresh()
  }
  function start() {
    return run(async () => {
      const mode = await api<{ desktop: boolean }>('workspace')
      setDesktop(mode.desktop)
      const items = await refresh()
      if (mode.desktop) return
      const recent = items.find((e) => e.key === localStorage.getItem('recent')) ?? items[0]
      if (recent) await load(recent.key)
      else await createStarter()
    })
  }
  useEffect(() => {
    void start()
  }, [])
  useEffect(() => {
    if (!dirty) return
    const warn = (e: BeforeUnloadEvent) => {
      e.preventDefault()
      e.returnValue = true
    }
    window.addEventListener('beforeunload', warn)
    return () => window.removeEventListener('beforeunload', warn)
  }, [dirty])
  useEffect(() => {
    if (!dirty || busy || pauseAutosave || error || conflict || refreshing) return
    const timer = setTimeout(() => void run(save), 900)
    return () => clearTimeout(timer)
  }, [theme, dirty, busy, pauseAutosave, error, pack, conflict, refreshing])
  useEffect(() => {
    if (!notice) return
    const id = setTimeout(() => notify(''), 4000)
    return () => clearTimeout(id)
  }, [notice])
  function select(id: string) {
    set((v) => v && { ...v, id })
    inspect(false)
    if (theme) setPages((p) => ({ ...p, ...reveal(theme.root, id) }))
  }
  function commit(next: Theme, id = node?.id) {
    if (!current || !id || next === current.theme) return
    history.current.past.push(current)
    if (history.current.past.length > 100) history.current.past.shift()
    history.current.future = []
    if (next.root !== current.theme.root)
      setPages((pages) => remapPages(current.theme.root, next.root, pages))
    set({ theme: next, id })
  }
  function edit(mutate: (t: Theme) => void, id?: string) {
    if (!current) return
    const next = produce(current.theme, (t) => {
      mutate(t)
    })
    commit(next, id ?? (find(next.root, current.id) ? current.id : next.root.id))
  }
  function undo(redo = false) {
    const { past, future } = history.current
    const value = (redo ? future : past).pop()
    if (!value || !current) return
    ;(redo ? past : future).push(current)
    set(value)
    setPages((p) => ({
      ...remapPages(current.theme.root, value.theme.root, p),
      ...reveal(value.theme.root, value.id),
    }))
  }
  async function save() {
    if (!theme || !pack) return
    if (conflict) throw Error('Save a copy or load the CLI changes before continuing.')
    if (dirty) {
      const result = await api<{ revision: string }>(
        'packs/' + pack.key,
        { layout: validate(theme), revision: pack.revision },
        'PUT',
      )
      setPack({ ...pack, layout: theme, revision: result.revision })
      list((items) => items.map((e) => (e.key === pack.key ? { ...e, id: theme.id, name: theme.name } : e)))
      return result.revision
    }
    return pack.revision
  }
  function add(item: LayoutNode, duplicate = false) {
    if (!theme || !node) return
    const ancestor = parent(theme.root, node.id)
    const dest = duplicate ? ancestor : node.layout ? node : ancestor
    if (!dest) return
    if (dest.layout === 'pager' && !item.layout) {
      fail('Select a page first, or add a panel to the pager.')
      return
    }
    const index = duplicate ? dest.children!.indexOf(node) + 1 : undefined
    if (duplicate && item.bounds) {
      item.bounds[0] += 16
      item.bounds[1] += 16
    }
    const next = produce(theme, (t) => {
      insert(find(t.root, dest.id)!, item, index)
    })
    commit(next, item.id)
    setPages((p) => ({ ...p, ...reveal(next.root, item.id) }))
    open(undefined)
    inspect(false)
  }
  function command(action: 'duplicate' | 'remove' | 'up' | 'down') {
    if (!theme || !node) return
    const p = parent(theme.root, node.id)
    if (!p?.children) return
    const index = p.children.indexOf(node)
    if (action === 'duplicate') return add(copyNode(node), true)
    if (action === 'remove') {
      edit((t) => {
        find(t.root, p.id)!.children!.splice(index, 1)
      }, p.id)
      return
    }
    const next = index + (action === 'up' ? -1 : 1)
    if (next >= 0 && next < p.children.length) edit((t) => move(t.root, node.id, p.id, next))
  }
  useEffect(() => {
    function key(e: KeyboardEvent) {
      if (dialog || busy) return
      const mod = e.metaKey || e.ctrlKey
      const k = e.key.toLowerCase()
      if (mod && k === 's') {
        e.preventDefault()
        if (!conflict) void run(save)
        return
      }
      if ((e.target as HTMLElement).matches('input,textarea,select')) return
      if (mod && k === 'z') {
        e.preventDefault()
        undo(e.shiftKey)
      }
      if (mod && k === 'y') {
        e.preventDefault()
        undo(true)
      }
      if (mod && k === 'd') {
        e.preventDefault()
        command('duplicate')
      }
      if (k === 'delete' || k === 'backspace') {
        e.preventDefault()
        command('remove')
      }
      if (node?.bounds && k.startsWith('arrow')) {
        e.preventDefault()
        edit((t) => {
          const box = find(t.root, node.id)!.bounds!
          box[k === 'arrowleft' || k === 'arrowright' ? 0 : 1] +=
            (e.shiftKey ? 10 : 1) * (k === 'arrowleft' || k === 'arrowup' ? -1 : 1)
        })
      }
    }
    window.addEventListener('keydown', key)
    return () => window.removeEventListener('keydown', key)
  })
  return {
    desktop,
    forget,
    pack,
    setPack,
    entries,
    activate,
    refresh,
    load,
    dialog,
    open,
    error,
    fail,
    notice,
    notify,
    busy,
    switching: activity === 'switching',
    switchProject: (task: () => Promise<unknown>) => run(task, 'switching'),
    run,
    dirty,
    conflict: !!conflict,
    refreshing,
    loadChanges: () => {
      if (!conflict || busy || refreshing) return
      fail('')
      applyUpdate(conflict)
    },
    save,
    theme,
    node,
    edit,
    select,
    undo,
    canUndo: !!history.current.past.length,
    canRedo: !!history.current.future.length,
    command,
    add,
    commit,
    showTheme,
    inspect,
    pages,
    setPages,
    simulate,
    play,
    telemetry,
    sensors,
    createStarter,
    start,
  }
}
