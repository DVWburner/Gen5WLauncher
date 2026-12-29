import { useState } from 'react'
import { Download } from 'lucide-react'
import { dataURL, download, response } from '../api.ts'
import type { Studio } from '../useStudio.ts'

async function writeUSB(files: Record<string, Uint8Array>, root: FileSystemDirectoryHandle) {
  for (const [name, data] of Object.entries(files)) {
    const parts = name.split('/')
    if (parts.some((p) => !p || p === '.' || p === '..' || p.includes('\\'))) throw Error('Invalid USB path')
    const filename = parts.pop()!
    let dir = root
    for (const part of parts) dir = await dir.getDirectoryHandle(part, { create: true })
    const handle = await dir.getFileHandle(filename, { create: true })
    const stream = await handle.createWritable()
    await stream.write(Uint8Array.from(data))
    await stream.close()
  }
}

export function Export({ s, thumbnail }: { s: Studio; thumbnail: () => Promise<string> }) {
  const activeKey = s.pack!.key
  const [selected, choose] = useState([activeKey])
  const [previewKey, setPreviewKey] = useState<string>()
  const preview = previewKey !== undefined
  const keys = preview ? [previewKey] : selected
  const [installer, include] = useState(false)
  const [custom, set] = useState<File>()
  const needsZip = installer && !custom
  const canExport = !needsZip && (keys.length > 0 || installer)
  const picker = (
    window as Window & { showDirectoryPicker?: (o: { mode: string }) => Promise<FileSystemDirectoryHandle> }
  ).showDirectoryPicker
  const theme = s.theme!
  function release(folder = false) {
    void s.run(async () => {
      const revision = await s.save()
      const result = await response(
        'packs/' + s.pack!.key + (folder ? '/folder?revision=' + revision : '/export'),
        folder ? undefined : { revision, thumbnail: await thumbnail() },
      )
      download(await result.blob(), result.headers.get('content-disposition')?.split('"')[1] || 'theme.zip')
      s.open(undefined)
    })
  }
  function usb(direct = false) {
    void s.run(async () => {
      const dir = direct && picker ? await picker.call(window, { mode: 'readwrite' }) : undefined
      if (dir && installer) {
        const config = await dir.getFileHandle('NEMESIS.data').catch((e) => {
          if (e.name !== 'NotFoundError') throw e
        })
        if (
          config &&
          !/^path=packages\/gen5w\.launcher\.zip\s*$/m.test(await (await config.getFile()).text())
        )
          throw Error('This drive already contains a different NEMESIS installer. Select another folder.')
      }
      if (
        dir &&
        !confirm(
          'Write the selected files to ' +
            dir.name +
            '? Existing files with the same paths will be replaced.',
        )
      )
        return
      const revision = await s.save()
      const r = await response('packs/usb', {
        active: s.pack!.key,
        revision,
        keys,
        preview,
        installer,
        installerZip: installer && custom ? await dataURL(custom) : undefined,
      })
      if (dir) {
        const { unzipSync } = await import('fflate')
        await writeUSB(unzipSync(new Uint8Array(await r.arrayBuffer())), dir)
        s.notify('Wrote USB files to ' + dir.name)
      } else download(await r.blob(), 'Gen5WLauncher-USB.zip')
      s.open(undefined)
    })
  }
  return (
    <>
      <h3>
        {theme.name} · v{theme.version} · r{theme.revision}
      </h3>
      <p>ThemePack includes a preview and referenced assets. Workspace keeps unused files too.</p>
      <div className="row wrap">
        <button className="primary" onClick={() => release()}>
          <Download />
          ThemePack ZIP
        </button>
        <button onClick={() => release(true)}>Workspace ZIP</button>
        <button onClick={() => download(new Blob([JSON.stringify(theme, null, 2)]), 'layout.json')}>
          layout.json
        </button>
      </div>
      <hr />
      <h3>USB export</h3>
      <fieldset className="usb-layout">
        <legend className="sr-only">USB folder layout</legend>
        <label>
          <input
            type="radio"
            name="usb-layout"
            checked={!preview}
            onChange={() => setPreviewKey(undefined)}
          />
          <span>
            <strong>Theme folders</strong>
            One or more themes
          </span>
          <code>Gen5WLauncher/packs/&lt;id&gt;/</code>
        </label>
        <label>
          <input
            type="radio"
            name="usb-layout"
            checked={preview}
            onChange={() =>
              setPreviewKey(selected.includes(activeKey) ? activeKey : (selected[0] ?? activeKey))
            }
          />
          <span>
            <strong>Preview folder</strong>
            One theme for live preview
          </span>
          <code>Gen5WLauncher/pack/</code>
        </label>
      </fieldset>
      <fieldset className="usb-themes">
        <legend>{preview ? 'Choose one theme' : `Themes · ${keys.length} selected`}</legend>
        <div>
          {s.entries.map(({ key, name }) => (
            <label key={key}>
              <input
                type={preview ? 'radio' : 'checkbox'}
                name="usb-theme"
                checked={keys.includes(key)}
                onChange={(ev) => {
                  if (preview) setPreviewKey(key)
                  else choose(ev.target.checked ? [...selected, key] : selected.filter((k) => k !== key))
                }}
              />
              {name}
            </label>
          ))}
        </div>
      </fieldset>
      <label className="usb-installer">
        <input type="checkbox" checked={installer} onChange={(e) => include(e.target.checked)} />
        Include NEMESIS launcher installer
      </label>
      {installer && (
        <label>
          Gen5W Launcher USB ZIP (required)
          <input type="file" accept=".zip" onChange={(e) => set(e.target.files?.[0])} />
        </label>
      )}
      <p>
        {needsZip
          ? 'Choose the launcher installer ZIP to continue.'
          : canExport
            ? 'Extract or write to the USB drive root. Matching files will be replaced.'
            : 'Select a theme or include the launcher installer to export.'}
      </p>
      <div className="row wrap">
        <button disabled={!canExport} onClick={() => usb()}>
          Download USB ZIP
        </button>
        {picker && (
          <button className="primary" disabled={!canExport} onClick={() => usb(true)}>
            Write to folder…
          </button>
        )}
      </div>
    </>
  )
}
