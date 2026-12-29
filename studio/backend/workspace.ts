import { randomUUID } from 'node:crypto'
import {
  closeSync,
  openSync,
  rmdirSync,
  existsSync,
  lstatSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  realpathSync,
  renameSync,
  rmSync,
  writeFileSync,
} from 'node:fs'
import { isAbsolute, join, resolve } from 'node:path'
import { workspaceKey } from '../shared/model.ts'
import { type Files, PackError, parseJson, record, safePath } from './packs-archive.ts'

export type Purpose = 'create' | 'duplicate' | 'download' | 'import' | 'open'
export type DesktopOptions = {
  chooseFolder: (purpose: Purpose) => Promise<string | undefined>
  openFolder: (path: string) => Promise<void>
  starter: string
}
export class Cancelled extends Error {}

export class MissingProjectFolder extends PackError {
  constructor() {
    super(
      'Project folder was deleted or moved. Restore it or use Open folder to select its new location.',
      404,
    )
  }
}

function directory(path: string, registered = false) {
  const stat = isAbsolute(path) ? lstatSync(path, { throwIfNoEntry: false }) : undefined
  if (!stat && registered) throw new MissingProjectFolder()
  if (!stat?.isDirectory()) throw new PackError('Theme folder unavailable. Open the folder again.', 404)
  return realpathSync.native(path)
}
function child(parent: string, name: string) {
  const base =
    Array.from(
      name
        .normalize()
        .replace(/[^\p{L}\p{M}\p{N} _-]+/gu, ' ')
        .replace(/\s+/g, ' '),
    )
      .slice(0, 48)
      .join('')
      .trim() || 'Theme'
  const title = /^(con|aux|prn|nul|com\d|lpt\d)$/i.test(base) ? '_' + base : base
  for (let i = 1; ; i++) {
    const path = join(parent, safePath(i === 1 ? title : title + ' ' + i))
    try {
      mkdirSync(path)
      return path
    } catch (e) {
      if ((e as NodeJS.ErrnoException).code !== 'EEXIST') throw e
    }
  }
}

// Only native folder selections and directories we create can enter the desktop registry.
export class Workspace {
  private readonly index: string
  private folders = new Map<string, string>()
  readonly starter: string

  constructor(
    private readonly root: string,
    readonly desktop?: DesktopOptions,
  ) {
    mkdirSync(root, { recursive: true })
    this.starter = desktop?.starter ?? resolve('android/app/assets/packs/default')
    this.index = join(root, 'folders.json')
    if (desktop && existsSync(this.index)) {
      if (!lstatSync(this.index).isFile()) throw new PackError('Invalid recent folders file.')
      for (const [key, path] of Object.entries(record(parseJson(readFileSync(this.index))))) {
        if (workspaceKey.test(key) && typeof path === 'string' && isAbsolute(path))
          this.folders.set(key, path)
      }
    }
  }

  keys() {
    if (this.desktop) return [...this.folders.keys()]
    return readdirSync(this.root, { withFileTypes: true })
      .filter((e) => e.isDirectory() && workspaceKey.test(e.name))
      .map((e) => e.name)
  }

  directory(key: string) {
    if (typeof key !== 'string' || !workspaceKey.test(key)) throw new PackError('Invalid theme key.')
    const path = this.desktop ? this.folders.get(key) : resolve(this.root, key)
    if (!path) throw new PackError('Theme no longer exists.', 404)
    const canonical = directory(path, !!this.desktop)
    if (this.desktop && canonical !== path)
      throw new PackError('Theme location changed. Open the folder again.')
    return canonical
  }

  private persist(next: Map<string, string>) {
    const stage = join(this.root, '.' + randomUUID())
    try {
      writeFileSync(stage, JSON.stringify(Object.fromEntries(next)), { flag: 'wx', mode: 0o600 })
      renameSync(stage, this.index)
      this.folders = next
    } finally {
      rmSync(stage, { force: true })
    }
  }

  forget(key: string) {
    if (!this.desktop) return renameSync(this.directory(key), join(this.root, '.deleted-' + key))
    const next = new Map(this.folders)
    if (!next.delete(key)) throw new PackError('Unknown theme.', 404)
    this.persist(next)
  }

  private async choose(purpose: Purpose) {
    if (!this.desktop) throw new PackError('Folder selection is unavailable.')
    const selected = await this.desktop.chooseFolder(purpose)
    if (!selected) throw new Cancelled()
    const path = directory(selected)
    if (path === directory(this.root)) throw new PackError('Choose a folder outside Studio settings.')
    return path
  }

  async open<T>(inspect: (path: string, key: string) => T) {
    const path = await this.choose('open')
    const key = [...this.folders].find(([, value]) => value === path)?.[0] ?? randomUUID()
    const result = inspect(path, key)
    if (!this.folders.has(key)) this.persist(new Map(this.folders).set(key, path))
    return result
  }

  async create<T>(
    purpose: Exclude<Purpose, 'open'>,
    groups: { name: string; files: Files }[],
    inspect: (path: string, key: string) => T,
  ) {
    const parent = this.desktop ? await this.choose(purpose) : this.root
    const download = purpose === 'download'
    if (this.desktop && !download && readdirSync(parent).length)
      throw new PackError('Choose an empty folder. Studio will not replace existing files.')
    const next = new Map(this.folders)
    const dirs = new Set<string>()
    const written: string[] = []
    try {
      const results = groups.map(({ name, files }) => {
        let dir = parent
        const key = randomUUID()
        if (!this.desktop || download || groups.length > 1) {
          dir = child(parent, this.desktop ? name : key)
          dirs.add(dir)
        }
        for (const [file, bytes] of files) {
          const parts = safePath(file).split('/')
          const base = parts.pop()!
          let folder = dir
          for (const part of parts) {
            folder = join(folder, part)
            if (!dirs.has(folder)) {
              mkdirSync(folder)
              dirs.add(folder)
            }
          }
          const path = join(folder, base)
          const fd = openSync(path, 'wx')
          written.push(path)
          try {
            writeFileSync(fd, bytes)
          } finally {
            closeSync(fd)
          }
        }
        if (this.desktop) {
          const canonical = directory(dir)
          for (const [oldKey, path] of next) if (canonical === path) next.delete(oldKey)
          next.set(key, canonical)
        }
        return inspect(dir, key)
      })
      if (this.desktop) this.persist(next)
      return results[0]
    } catch (e) {
      // Never recursively remove a user-selected directory or files added by another app.
      for (const file of written) rmSync(file, { force: true })
      for (const dir of [...dirs].reverse()) rmdirSync(dir)
      throw e
    }
  }
}
