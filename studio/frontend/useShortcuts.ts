import { useEffect } from 'react'
import type { Studio } from './useStudio.ts'

export function useShortcuts({ dialog, actions, nudge }: Studio) {
  useEffect(() => {
    function key(e: KeyboardEvent) {
      if (dialog || e.defaultPrevented || e.isComposing) return
      function trigger(name: keyof typeof actions) {
        e.preventDefault()
        actions[name].onClick?.()
      }

      const mod = e.metaKey || e.ctrlKey
      const k = e.key.toLowerCase()
      if (mod && k === 's') return trigger('save')

      const target = e.target as HTMLElement
      const field = target.matches('input,textarea,select')
      if (field && !target.closest('.inspector')) return
      if (mod && k === 'z') return trigger(e.shiftKey ? 'redo' : 'undo')
      if (mod && k === 'y') return trigger('redo')
      if (field) return
      if (mod && k === 'd') return trigger('duplicate')
      if (k === 'delete' || k === 'backspace') return trigger('remove')

      if (!nudge) return
      const step = e.shiftKey ? 10 : 1
      if (e.key === 'ArrowLeft') nudge(-step, 0)
      else if (e.key === 'ArrowRight') nudge(step, 0)
      else if (e.key === 'ArrowUp') nudge(0, -step)
      else if (e.key === 'ArrowDown') nudge(0, step)
      else return
      e.preventDefault()
    }
    window.addEventListener('keydown', key)
    return () => window.removeEventListener('keydown', key)
  })
}
