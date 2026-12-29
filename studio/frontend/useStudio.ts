import { useEffect, useRef, useState } from 'react'
import { useLocation } from 'react-router'
import { produce } from 'immer'
import type { LayoutNode } from '../shared/model.ts'
import { accepts, find, insert, move, parent, replaceLayer, reveal, copyNode } from './tree.ts'
import { useAndroidPreview } from './useAndroidPreview.ts'
import { useEditorHistory } from './useEditorHistory.ts'
import { useProject } from './useProject.ts'
import { useShortcuts } from './useShortcuts.ts'

export type Dialog =
  | 'welcome'
  | 'settings'
  | 'library'
  | 'new'
  | 'add'
  | 'actionPresets'
  | 'export'
  | 'assets'
  | 'store'
  | 'json'
  | 'ai'
  | 'news'
  | 'simulation'
  | 'saveAs'
type Activity = 'working' | 'switching'
export type Studio = ReturnType<typeof useStudio>

function action(enabled: boolean, onClick: () => void) {
  return { disabled: !enabled, onClick: enabled ? onClick : undefined }
}

export function useStudio() {
  const full = useLocation().pathname === '/preview'
  const [dialog, open] = useState<Dialog>()
  const [notice, notify] = useState('')
  const [error, fail] = useState('')
  const [activity, lock] = useState<Activity>()
  const busy = activity !== undefined
  const [playing, play] = useState(false)
  const simulate = full || playing
  const [telemetry, sensors] = useState<Record<string, string>>({})
  const running = useRef(false)
  const { reset: resetEditor, applyLayout, undo, canUndo, canRedo, ...editor } = useEditorHistory()
  const { theme, node, edit, commit, setPages, inspect } = editor
  const project = useProject({
    theme,
    applyLayout(layout) {
      if (dialog === 'actionPresets' && node && !find(layout.root, node.id)) open(undefined)
      applyLayout(layout)
    },
    dialog,
    busy,
    error,
    run,
    fail,
    notify,
    reset(theme) {
      resetEditor(theme)
      open(undefined)
      if (theme) play(false)
    },
  })

  const preview = useAndroidPreview(project.desktop, notify)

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
  useEffect(() => {
    if (!notice) return
    const id = setTimeout(() => notify(''), 4000)
    return () => clearTimeout(id)
  }, [notice])

  function add(item: LayoutNode, duplicate = false) {
    if (!theme || !node) return
    const ancestor = parent(theme.root, node.id)
    const dest = duplicate ? ancestor : node.layout ? node : ancestor
    if (!dest) return
    if (!accepts(dest, item)) {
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
    if (action === 'duplicate') return add(copyNode(node), true)
    if (action === 'remove') return edit((t) => replaceLayer(t.root, node.id), p.id)
    const next = p.children.indexOf(node) + (action === 'up' ? -1 : 1)
    if (next >= 0 && next < p.children.length) edit((t) => move(t.root, node.id, p.id, next))
  }

  function saveLocally() {
    void run(async () => {
      await project.save()
      notify('Saved locally')
    })
  }
  function nudge(dx: number, dy: number) {
    edit((t) => {
      const bounds = find(t.root, node!.id)!.bounds!
      bounds[0] += dx
      bounds[1] += dy
    })
  }

  const ready = !dialog && !busy
  const canEditLayer = ready && !simulate && !!node && node !== theme?.root
  const actions = {
    save: action(ready && !!theme && !project.conflict, saveLocally),
    undo: action(ready && canUndo, () => undo()),
    redo: action(ready && canRedo, () => undo(true)),
    duplicate: action(canEditLayer, () => command('duplicate')),
    remove: action(canEditLayer, () => command('remove')),
    up: action(canEditLayer, () => command('up')),
    down: action(canEditLayer, () => command('down')),
  }

  const studio = {
    ...project,
    ...preview,
    ...editor,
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
    actions,
    nudge: canEditLayer && node.bounds ? nudge : undefined,
    full,
    add,
    simulate,
    play,
    telemetry,
    sensors,
  }
  useShortcuts(studio)
  return studio
}
