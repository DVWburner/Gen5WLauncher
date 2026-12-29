import { useEffect, useRef, useState } from 'react'
import { api, dataURL, type Pack } from '../api.ts'
import { find } from '../tree.ts'
import type { Studio } from '../useStudio.ts'
import { animationFolders, animationInfo, imageSource } from '../preview/media.ts'

function isAnimation(path: string) {
  return path === 'anim' || path.startsWith('anim/')
}

function Thumbnail({ pack, path }: { pack: Pack; path: string }) {
  const image = useRef<HTMLImageElement>(null)
  const { key, assets } = pack
  useEffect(() => {
    const target = image.current!
    const controller = new AbortController()
    const { signal } = controller
    const asset = (file: string) => '/api/packs/' + key + '/asset?path=' + encodeURIComponent(file)
    async function load() {
      let file = path
      if (isAnimation(path)) {
        const { frames } = await animationInfo(path, assets, asset, signal)
        if (!frames.length) return
        file += '/' + frames[0]
      }
      const src = await imageSource(file, asset, signal)
      if (!signal.aborted) target.src = src
    }
    const observer = new IntersectionObserver(([entry]) => {
      if (!entry.isIntersecting) return
      observer.disconnect()
      load().catch(() => {})
    })
    observer.observe(target)
    return () => {
      observer.disconnect()
      controller.abort()
    }
  }, [key, assets, path])
  return <img ref={image} loading="lazy" className="object-contain h-16 w-full" alt="" />
}

export function Assets({ s }: { s: Studio }) {
  const [mode, change] = useState('raw')
  const [filter, search] = useState('')
  const pack = s.pack!
  const assets = [
    ...animationFolders(pack.assets),
    ...pack.assets.filter((path) => !path.startsWith('anim/') && !path.endsWith('layout.json')),
  ]
  function apply(path: string, target: string, fps = 16) {
    s.edit((t) => {
      const node = find(t.root, s.node!.id)!
      if (target === 'wallpaper') {
        if (isAnimation(path)) Object.assign(t.background, { type: 'animated_frames', framesDir: path, fps })
        else if (path.endsWith('.gif')) Object.assign(t.background, { type: 'animated_gif', gifAsset: path })
        else Object.assign(t.background, { type: 'bitmap', bitmapAsset: path })
      } else if (target === 'card') {
        node.style ??= {}
        if (isAnimation(path) || path.endsWith('.gif'))
          Object.assign(node.style, { bgAnimAsset: path, bgAnimFps: fps })
        else node.style.bgBitmapAsset = path
      } else if (target === 'font') {
        node.style ??= {}
        node.style.fontFamily = path
      } else {
        node.icon = path
        if (!path.endsWith('.svg')) node.bitmapAsset = path
        else delete node.bitmapAsset
      }
    })
    s.open(undefined)
  }
  return (
    <>
      <form
        onSubmit={(e) => {
          e.preventDefault()
          const data = new FormData(e.currentTarget)
          const file = data.get('file') as File
          void s.run(async () => {
            const result = await api<{ path: string; assets: string[] }>('packs/' + pack.key + '/asset', {
              ...Object.fromEntries(data),
              file: undefined,
              name: file.name,
              data: await dataURL(file),
              mode,
              ...Object.fromEntries(
                ['width', 'height', 'fps', 'quality', 'maxFrames']
                  .filter((k) => data.has(k))
                  .map((k) => [k, Number(data.get(k))]),
              ),
            })
            s.setPack({ ...pack, assets: result.assets })
            if (mode === 'wallpaper' || mode === 'frames')
              apply(result.path, 'wallpaper', Number(data.get('fps')) || 16)
            else {
              search(result.path)
              s.notify('Added ' + result.path)
            }
          })
        }}
      >
        <div className="row">
          <select aria-label="Import mode" value={mode} onChange={(e) => change(e.target.value)}>
            <option value="raw">Original image, SVG or font</option>
            <option value="image">Resize image</option>
            <option value="wallpaper">Set wallpaper</option>
            <option value="frames">GIF or video to frames</option>
          </select>
          <input required type="file" name="file" />
        </div>
        {mode !== 'raw' && (
          <div key={mode} className="row">
            {Object.entries(
              mode === 'frames'
                ? { width: 960, height: 360, fps: 16, quality: 82, maxFrames: 96 }
                : mode === 'image'
                  ? { width: 960 }
                  : { width: 1920, height: 720, quality: 88 },
            ).map(([key, val]) => (
              <label key={key}>
                {key}
                <input name={key} required min="1" type="number" defaultValue={val} />
              </label>
            ))}
          </div>
        )}
        {mode === 'frames' && <p>Video conversion uses FFmpeg from your PATH.</p>}
        <div className="row my-3">
          <button className="primary">Import asset</button>
          <button
            type="button"
            onClick={() => {
              if (confirm('Save this theme and permanently delete its unused assets?'))
                void s.run(async () => {
                  const revision = await s.save()
                  const r = await api<{ deleted: number }>('packs/' + pack.key + '/clean', { revision })
                  await s.load(pack.key)
                  s.notify('Removed ' + r.deleted + ' unused files.')
                })
            }}
          >
            Clean unused files
          </button>
        </div>
      </form>
      <input placeholder="Search assets" value={filter} onChange={(e) => search(e.target.value)} />
      <div className="grid grid-cols-3 gap-2 mt-3">
        {assets
          .filter((path) => path.toLowerCase().includes(filter.toLowerCase()))
          .map((path) => {
            const font = /\.(otf|ttf)$/i.test(path)
            const animation = isAnimation(path)
            return (
              <article key={path} className="min-w-0">
                {!font && <Thumbnail pack={pack} path={path} />}
                <p className="truncate" title={path}>
                  {path}
                </p>
                <div className="row wrap">
                  {(font ? ['font'] : animation ? ['wallpaper', 'card'] : ['icon', 'wallpaper', 'card']).map(
                    (k) => (
                      <button key={k} onClick={() => apply(path, k)}>
                        {k}
                      </button>
                    ),
                  )}
                </div>
              </article>
            )
          })}
      </div>
    </>
  )
}
