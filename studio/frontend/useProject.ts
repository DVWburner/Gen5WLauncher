import { useEffect, useState } from 'react'
import type { Theme } from '../shared/model.ts'
import { api, importFiles, type Entry, type Pack } from './api.ts'
import { validate } from './tree.ts'
import type { Dialog } from './useStudio.ts'
import { useProjectUpdates } from './useProjectUpdates.ts'

type ProjectOptions = {
  theme?: Theme
  reset: (theme?: Theme) => void
  applyLayout: (layout: Theme) => void
  dialog?: Dialog
  busy: boolean
  error: string
  run: (task: () => Promise<unknown>) => Promise<void>
  fail: (message: string) => void
  notify: (message: string) => void
}

export function useProject({
  theme,
  reset,
  applyLayout,
  dialog,
  busy,
  error,
  run,
  fail,
  notify,
}: ProjectOptions) {
  const [desktop, setDesktop] = useState(false)
  const [pack, setPack] = useState<Pack>()
  const [conflict, setConflict] = useState<Pack>()
  const [entries, list] = useState<Entry[]>([])
  const pauseAutosave = dialog !== undefined && dialog !== 'welcome' && dialog !== 'settings'
  const dirty = theme !== pack?.layout

  function recordSaved(next: Pack) {
    setPack(next)
    const { key, layout } = next
    list((items) => items.map((e) => (e.key === key ? { ...e, id: layout.id, name: layout.name } : e)))
  }

  function applyUpdate(next: Pack) {
    if (!theme || pack?.key !== next.key) return
    applyLayout(next.layout)
    recordSaved(next)
    setConflict(undefined)
    notify('Updated from CLI')
  }
  const refreshing = useProjectUpdates(
    desktop ? pack?.key : undefined,
    busy || dialog === 'json',
    (next) => {
      if (!pack || next.key !== pack.key) return
      const layoutChanged = next.revision !== pack.revision
      if (layoutChanged && !dirty) return applyUpdate(next)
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
    reset(next.layout)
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
      setPack(undefined)
      setConflict(undefined)
      reset()
      localStorage.removeItem('recent')
    }
    await refresh()
  }
  async function openProject(acquire: () => Promise<Pack>, source: 'project' | 'draft' = 'project') {
    if (source !== 'draft') await save()
    activate(await acquire())
    await refresh()
  }
  function createStarter() {
    return openProject(() => api<Pack>('packs', { starter: true }))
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

  async function save() {
    if (!theme || !pack) return
    if (conflict) throw Error('Save a copy or load the CLI changes before continuing.')
    if (dirty) {
      const result = await api<{ revision: string }>(
        'packs/' + pack.key,
        { layout: validate(theme), revision: pack.revision },
        'PUT',
      )
      recordSaved({ ...pack, layout: theme, revision: result.revision })
      return result.revision
    }
    return pack.revision
  }

  return {
    desktop,
    forget,
    pack,
    setPack,
    entries,
    openProject,
    importProjects: (files: File[]) => openProject(() => importFiles(files)),
    openFolder: () => openProject(() => api<Pack>('packs/open', {})),
    load,
    dirty,
    conflict: !!conflict,
    refreshing,
    loadChanges: () => {
      if (!conflict || busy || refreshing) return
      fail('')
      applyUpdate(conflict)
    },
    save,
    createStarter,
    start,
  }
}
