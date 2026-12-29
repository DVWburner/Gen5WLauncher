import { useRef, useState } from 'react'
import { produce } from 'immer'
import type { Theme } from '../shared/model.ts'
import { find, remapPages, reveal } from './tree.ts'

type Snapshot = { theme: Theme; id: string }

export function useEditorHistory() {
  const [current, set] = useState<Snapshot>()
  const [pages, setPages] = useState<Record<string, number>>({})
  const [showTheme, inspect] = useState(false)
  const history = useRef<{ past: Snapshot[]; future: Snapshot[] }>({ past: [], future: [] })
  const theme = current?.theme
  const node = current && (find(current.theme.root, current.id) ?? current.theme.root)

  function reset(theme?: Theme) {
    set(theme && { id: theme.root.id, theme })
    history.current = { past: [], future: [] }
    if (theme) {
      setPages({})
      inspect(false)
    }
  }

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

  function applyLayout(layout: Theme) {
    if (!current) return
    commit(layout, find(layout.root, current.id) ? current.id : layout.root.id)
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

  return {
    reset,
    applyLayout,
    theme,
    node,
    edit,
    select,
    undo,
    canUndo: !!history.current.past.length,
    canRedo: !!history.current.future.length,
    commit,
    showTheme,
    inspect,
    pages,
    setPages,
  }
}
