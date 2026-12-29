import { useEffect } from 'react'
import type { Studio } from './useStudio.ts'
import { find } from './tree.ts'

export function useShortcuts({ dialog, busy, conflict, run, save, undo, command, edit, node }: Studio) {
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
}
