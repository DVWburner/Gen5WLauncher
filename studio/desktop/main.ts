import { app, BrowserWindow, dialog, protocol, session, shell } from 'electron'
import { createHash } from 'node:crypto'
import { EventEmitter } from 'node:events'
import { mkdirSync, readFileSync } from 'node:fs'
import { basename, join } from 'node:path'
import type { DesktopOptions } from '../backend/app.ts'
import { registerCli } from '../backend/cli-socket.ts'
import { runCli } from '../backend/cli.ts'
import { workspaceKey } from '../shared/model.ts'

const origin = 'studio://app'
protocol.registerSchemesAsPrivileged([
  { scheme: 'studio', privileges: { standard: true, secure: true, supportFetchAPI: true } },
])

const titles = {
  open: 'Open a theme folder containing layout.json',
  create: 'Choose an empty folder for your new theme',
  duplicate: 'Choose an empty folder for the copy',
  download: 'Choose where to create the theme folder',
  import: 'Choose an empty folder for the import',
}

async function registerStudio(win: BrowserWindow, profile: Electron.Session) {
  const root = app.getAppPath()
  const chooseFolder: DesktopOptions['chooseFolder'] = async (purpose) => {
    const open = purpose === 'open'
    const result = await dialog.showOpenDialog(win, {
      title: titles[purpose],
      buttonLabel: open ? 'Open theme' : purpose === 'download' ? 'Save here' : 'Use empty folder',
      properties: open ? ['openDirectory'] : ['openDirectory', 'createDirectory'],
    })
    return result.canceled ? undefined : result.filePaths[0]
  }
  const desktop: DesktopOptions = {
    starter: join(root, 'android/app/assets/packs/default'),
    chooseFolder,
    async openFolder(path) {
      const error = await shell.openPath(path)
      if (error) throw new Error(error)
    },
  }
  const { createStudio } = await import('../backend/app.ts')
  const { androidPreview } = await import('../../scripts/android/preview.ts')
  const studio = createStudio(join(app.getPath('userData'), 'library'), desktop, androidPreview())
  const html = readFileSync(join(root, 'studio/dist/index.html'), 'utf8')
  const hashes = Array.from(
    html.matchAll(/<script\b[^>]*>([\s\S]*?)<\/script>/gi),
    ([, code]) =>
      "'sha256-" + createHash('sha256').update(code.replace(/\r\n?/g, '\n')).digest('base64') + "'",
  )
  const changes = new EventEmitter()
  await registerCli(studio, app.getPath('userData'), process.argv.includes('--enable-cli'), (key) =>
    changes.emit(key),
  )
  profile.protocol.handle('studio', async (request) => {
    const { host, pathname, search } = new URL(request.url)
    const source = request.headers.get('origin')
    if (host !== 'app' || (source && source !== origin)) return new Response(null, { status: 403 })
    const { method } = request
    if (pathname === '/' && method === 'GET')
      return new Response(html, {
        headers: {
          'content-type': 'text/html; charset=utf-8',
          'content-security-policy': [
            "default-src 'self'",
            'script-src ' + hashes.join(' '),
            "style-src 'self' 'unsafe-inline'",
            "img-src 'self' data: blob:",
            "media-src 'self' blob: data:",
            "font-src 'self' data:",
            "frame-ancestors 'none'",
            "object-src 'none'",
            "base-uri 'none'",
            "form-action 'none'",
          ].join('; '),
        },
      })
    if (!pathname.startsWith('/api/') || !['GET', 'POST', 'PUT', 'DELETE'].includes(method))
      return new Response(null, { status: 404 })
    const key = /^\/api\/packs\/([^/]+)\/events$/.exec(pathname)?.[1]
    if (method === 'GET' && key && workspaceKey.test(key)) {
      let invalidate: () => void
      const body = new ReadableStream<Uint8Array>({
        start(controller) {
          invalidate = () => {
            if ((controller.desiredSize ?? 0) > 0) controller.enqueue(Buffer.from('data: changed\n\n'))
          }
          changes.on(key, invalidate)
          invalidate()
        },
        cancel() {
          changes.off(key, invalidate)
        },
      })
      return new Response(body, {
        headers: { 'content-type': 'text/event-stream', 'cache-control': 'no-store' },
      })
    }
    const headers: Record<string, string> = {}
    for (const key of ['content-type', 'authorization']) {
      const value = request.headers.get(key)
      if (value) headers[key] = value
    }
    const reply = await studio.inject({
      method: method as 'GET' | 'POST' | 'PUT' | 'DELETE',
      url: pathname + search,
      headers,
      payload: request.body ? Buffer.from(await request.arrayBuffer()) : undefined,
    })
    const result = new Headers()
    for (const [key, value] of Object.entries(reply.headers))
      if (value !== undefined) result.set(key, String(value))
    return new Response(reply.statusCode === 204 ? null : new Uint8Array(reply.rawPayload), {
      status: reply.statusCode,
      headers: result,
    })
  })
  win.on('closed', () => profile.protocol.unhandle('studio'))
  app.once('will-quit', (event) => {
    event.preventDefault()
    void studio.close().finally(() => app.exit())
  })
}

async function start() {
  const profile = session.fromPartition('persist:studio', { cache: false })
  profile.setPermissionRequestHandler((_contents, _permission, callback) => callback(false))
  profile.setPermissionCheckHandler(() => false)
  const win = new BrowserWindow({
    width: 1500,
    height: 960,
    minWidth: 960,
    minHeight: 640,
    show: false,
    backgroundColor: '#0e141e',
    autoHideMenuBar: true,
    webPreferences: { session: profile, sandbox: true, contextIsolation: true, nodeIntegration: false },
  })
  await registerStudio(win, profile)
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  win.webContents.on('will-navigate', (event) => event.preventDefault())
  win.webContents.on('will-prevent-unload', (event) => {
    if (
      dialog.showMessageBoxSync(win, {
        message: 'Discard unsaved changes?',
        type: 'warning',
        buttons: ['Keep editing', 'Discard changes'],
        cancelId: 0,
        defaultId: 0,
      }) === 1
    )
      event.preventDefault()
  })
  profile.on('will-download', (event, item) => {
    const path = dialog.showSaveDialogSync(win, {
      defaultPath: join(app.getPath('downloads'), basename(item.getFilename())),
    })
    if (path) item.setSavePath(path)
    else event.preventDefault()
  })
  win.once('ready-to-show', () => win.show())
  await win.loadURL(origin + '/')
}

app.on('window-all-closed', () => app.quit())
const cli = process.argv.indexOf('--studio-cli')
if (cli !== -1) {
  const profile = app.getPath('userData')
  const cache = join(profile, 'cli-session')
  mkdirSync(cache, { recursive: true })
  app.setPath('sessionData', cache)
  void runCli(process.argv.slice(cli + 1), profile).then((code) => app.exit(code))
} else if (app.requestSingleInstanceLock()) {
  app.on('second-instance', () => {
    const win = BrowserWindow.getAllWindows()[0]
    if (win?.isMinimized()) win.restore()
    win?.focus()
  })
  void app
    .whenReady()
    .then(start)
    .catch((error) => {
      dialog.showErrorBox('Cannot open Gen5W Studio', String(error))
      app.quit()
    })
} else app.quit()
