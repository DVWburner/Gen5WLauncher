import type { Theme } from '../shared/model.ts'
export type Entry = { key: string; name: string; id: string; folder?: string }
export type Pack = { key: string; layout: Theme; assets: string[]; revision: string }
export async function response(
  path: string,
  body?: unknown,
  method = body === undefined ? 'GET' : 'POST',
  token?: string,
) {
  const r = await fetch('/api/' + path, {
    method,
    headers: {
      ...(body !== undefined
        ? { 'content-type': body instanceof File ? 'application/zip' : 'application/json' }
        : {}),
      ...(token ? { Authorization: 'Bearer ' + token } : {}),
    },
    body: body instanceof File ? body : JSON.stringify(body),
  })
  if (r.status === 204) throw new DOMException('Folder selection cancelled', 'AbortError')
  if (!r.ok) {
    const data = await r.json().catch(() => null)
    throw Error(data?.error || data?.message || r.statusText)
  }
  return r
}
export async function api<T>(...args: Parameters<typeof response>): Promise<T> {
  return (await response(...args)).json()
}
export function dataURL(file: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const r = new FileReader()
    r.onload = () => resolve(String(r.result))
    r.onerror = () => reject(r.error)
    r.readAsDataURL(file)
  })
}
export async function importFiles(files: File[]) {
  if (!files.length) throw Error('Select a ZIP or theme folder.')
  if (files.length === 1 && /\.zip$/i.test(files[0].name)) return api<Pack>('packs/import', files[0])
  const entries: Record<string, string> = Object.create(null)
  for (const file of files) {
    const path = file.webkitRelativePath || file.name
    if (path.split('/').some((p) => p.startsWith('.') || p === '__MACOSX')) continue
    entries[path] = await dataURL(file)
  }
  return api<Pack>('packs/import', { files: entries })
}
export function download(data: Blob, name: string) {
  const a = document.createElement('a')
  a.href = URL.createObjectURL(data)
  a.download = name
  a.click()
  setTimeout(() => URL.revokeObjectURL(a.href), 10000)
}
