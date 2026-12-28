import { randomUUID } from 'node:crypto'
import metadata from '../../package.json' with { type: 'json' }

import type { LayoutNode, Theme } from '../shared/model.ts'
import {
  asset,
  digest,
  jsonBytes,
  PackError,
  parseJson,
  record,
  safePath,
  type Files,
} from './packs-archive.ts'

export const slug = (id: string) =>
  id
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9_-]/g, '_')
    .replace(/^_+|_+$/g, '')
    .slice(0, 48) || 'custom_theme'
export function blank(name = 'Untitled theme'): Theme {
  return {
    formatVersion: 2,
    id: slug(name),
    name,
    author: 'Gen5WStudio',
    version: '1.0.0',
    revision: 1,
    category: 'EV & Telemetry',
    referenceWidth: 1920,
    referenceHeight: 720,
    tokens: {
      showSystemBar: true,
      soundMode: 'system',
      speedUnit: 'kmh',
      tempUnit: 'F',
      cornerRadiusPx: 22,
      accentColor: '#FF38BDF8',
      okColor: '#FF10B981',
      warnColor: '#FFF59E0B',
      dangerColor: '#FFEF4444',
    },
    background: {
      type: 'animated_aurora',
      primaryColor: '#FF060B12',
      secondaryColor: '#FF0D1E34',
      accentColor: '#FF195F91',
      secondaryAccentColor: '#FF0E5A68',
      dimColor: '#48060B12',
      fps: 16,
      speed: 1,
    },
    root: { id: 'root_shell', type: 'panel', layout: 'freeform', style: { transparent: true }, children: [] },
  }
}

function aliases(target: unknown, keys: Record<string, string>) {
  const value = record(target)
  for (const [from, to] of Object.entries(keys)) {
    if (value[from] != null && value[to] == null) value[to] = value[from]
  }
}
function insets(value: unknown) {
  const items = Array.isArray(value) ? value : [value]
  if (!items.length) return
  if (!items.every(Number.isFinite)) throw new PackError('Expected numeric layout insets.')
  const [a, b = a, c = a, d = b] = items
  return [a, b, c, d].map((v) => Math.max(0, Math.round(v)))
}
function normalizeNode(node: LayoutNode, depth: number, ids = new Set<string>()) {
  record(node)
  if (depth > 64) throw new PackError('Layout is too deep.')
  node.style ??= {}
  aliases(node.style, {
    gradientEndColor: 'bgEndColor',
    fontSizePx: 'titleSizePx',
    animAsset: 'bgAnimAsset',
    animFps: 'bgAnimFps',
  })
  if (node.paddingPx != null) node.paddingPx = insets(node.paddingPx)
  if (node.marginPx != null) node.marginPx = insets(node.marginPx)
  if (node.style.paddingPx != null) node.style.paddingPx = insets(node.style.paddingPx)
  if (node.action) {
    aliases(node.action, {
      pkg: 'package',
      cls: 'class',
      action: 'intentAction',
      preset: 'cmd',
      page: 'cmd',
      tab: 'cmd',
    })
    if (node.action.extraIntKey && !node.action.extraKey)
      Object.assign(node.action, {
        extraKey: node.action.extraIntKey,
        extraType: 'int',
        extraVal: String(node.action.extraIntValue ?? 0),
      })
  }
  const panel = depth === 0 || node.type === 'panel' || Boolean(node.layout) || node.children != null
  if (node.id == null || node.id === '') node.id = (panel ? 'panel_' : 'w_') + randomUUID().slice(0, 6)
  validateFields(node, 'node')
  if (ids.has(node.id)) throw new PackError('Duplicate layer ID: ' + node.id)
  ids.add(node.id)
  for (const key of ['style', 'animation', 'indicator', 'action'] as const)
    if (node[key] != null) validateFields(node[key], key)
  if (panel) {
    node.type = 'panel'
    node.layout ??= 'flex_col'
    node.children ??= []
    for (const child of node.children) normalizeNode(child, depth + 1, ids)
  } else node.kind ??= node.type && node.type !== 'widget' ? node.type : 'tile'
}
export function layoutFrom(input: unknown) {
  const raw = record(input)
  const defaults = blank()
  if (!raw.root && !(Array.isArray(raw.pages) && raw.pages.length))
    throw new PackError('Theme needs a root panel or pages.')
  const layout = { ...raw } as Theme
  validateFields(layout, 'theme')
  if (layout.pages?.length && !layout.root?.children?.length) {
    layout.root = {
      id: 'root_pager',
      type: 'panel',
      layout: 'pager',
      showDots: layout.pages.length > 1,
      style: { transparent: true },
      children: layout.pages,
    }
  }
  delete layout.pages
  for (const [key, value] of Object.entries(defaults)) {
    const obj = record(layout)
    obj[key] ??= value
  }
  if (!Number.isSafeInteger(layout.revision)) throw new PackError('Expected an integer revision.')
  if (![1, 2].includes(layout.formatVersion)) throw new PackError('Expected a ThemePack v1 or v2 layout.')
  if (
    ![layout.referenceWidth, layout.referenceHeight].every((n) => Number.isInteger(n) && n > 0 && n <= 8192)
  )
    throw new PackError('Invalid theme resolution.')
  for (const key of ['tokens', 'background'] as const) {
    const obj = record(layout[key])
    for (const [prop, value] of Object.entries(defaults[key])) obj[prop] ??= value
  }
  aliases(layout.background, { posterAsset: 'bitmapAsset', animAsset: 'framesDir' })
  validateFields(layout.tokens, 'tokens')
  validateFields(layout.background, 'background')
  normalizeNode(layout.root, 0)
  layout.revision = Math.max(1, layout.revision)
  layout.category = layout.category.trim() || defaults.category
  return layout
}

const propertyOrder = {
  theme:
    'formatVersion id name author version revision category minAppVersion compatibleVersions createdAt updatedAt description referenceWidth referenceHeight tokens background root pages'.split(
      ' ',
    ),
  tokens:
    'showSystemBar soundMode speedUnit tempUnit cornerRadiusPx accentColor okColor warnColor dangerColor'.split(
      ' ',
    ),
  background:
    'type primaryColor secondaryColor accentColor secondaryAccentColor dimColor bitmapAsset framesDir gifAsset videoAsset fps speed'.split(
      ' ',
    ),
  node: 'id type kind layout pageTitle swipeEnabled visibleWhen hideMode showDots columns rows gapPx paddingPx bounds width height flexWeight colSpan rowSpan title subtitle icon animIcon badgeText telemetryKey unit minValue maxValue orientation showText wrapText maxLines scaleType bitmapAsset marginPx horizontalAlign verticalAlign style indicator animation action children'.split(
    ' ',
  ),
  style:
    'transparent bgColor bgEndColor gradientAngle pressedColor borderColor accentColor textColor subTextColor iconTint borderWidthPx cornerRadiusPx iconSizePx titleSizePx subtitleSizePx textAlign verticalAlign fontFamily fontWeight fontItalic opacity bgBitmapAsset bgAnimAsset bgAnimFps bgDimAlpha paddingPx'.split(
      ' ',
    ),
  indicator:
    'mode align activeFillColor inactiveFillColor activeBorderColor inactiveBorderColor activeTextColor inactiveTextColor fontFamily fontWeight fontItalic textSizePx cornerRadiusPx borderWidthPx gapPx padXPx padYPx dotWidthPx dotHeightPx activeDotWidthPx'.split(
      ' ',
    ),
  animation: 'pressScale enterDelayMs enterDurationMs idleEffect idleSpeed idleIntensity'.split(' '),
  action:
    'type package class intentAction extraKey extraType extraVal extraIntKey extraIntValue fallbackPackage fallbackClass cmd'.split(
      ' ',
    ),
}

const numberFields = new Set(
  'activeDotWidthPx bgAnimFps bgDimAlpha borderWidthPx colSpan columns cornerRadiusPx dotHeightPx dotWidthPx enterDelayMs enterDurationMs extraIntValue flexWeight formatVersion fps gapPx gradientAngle height iconSizePx idleIntensity idleSpeed maxLines maxValue minValue opacity padXPx padYPx pressScale referenceHeight referenceWidth revision rowSpan rows speed subtitleSizePx textSizePx titleSizePx width'.split(
    ' ',
  ),
)
const booleanFields = new Set(
  'fontItalic showDots showSystemBar showText swipeEnabled transparent wrapText'.split(' '),
)
const vectorFields = new Set('bounds marginPx paddingPx'.split(' '))
const objectFields = new Set('action animation background indicator root style tokens'.split(' '))

function validateFields(obj: unknown, section: keyof typeof propertyOrder) {
  const data = record(obj)
  for (const key of propertyOrder[section]) {
    const value = data[key]
    if (value == null) {
      if (value === null) delete data[key]
      continue
    }
    if (objectFields.has(key)) {
      record(value)
      continue
    }
    let valid: boolean
    if (booleanFields.has(key)) valid = typeof value === 'boolean'
    else if (numberFields.has(key)) valid = Number.isFinite(value)
    else if (vectorFields.has(key))
      valid = Array.isArray(value) && value.length === 4 && value.every(Number.isFinite)
    else if (key === 'compatibleVersions')
      valid = Array.isArray(value) && value.every((v) => typeof v === 'string')
    else if (key === 'children' || key === 'pages') valid = Array.isArray(value)
    else valid = typeof value === 'string'
    if (!valid) throw new PackError('Invalid ' + section + ' field: ' + key)
  }
}

function ordered(obj: object, section: keyof typeof propertyOrder) {
  const fieldNames = propertyOrder[section]
  const data = record(obj)
  const values = Object.fromEntries(fieldNames.map((name) => [name, undefined]))
  return { ...values, ...data }
}

export function layoutBytes(layout: Theme) {
  function node(item: LayoutNode): Record<string, unknown> {
    const data = ordered(item, 'node')
    for (const key of ['style', 'indicator', 'animation', 'action'] as const) {
      const child = item[key]
      if (child) data[key] = ordered(child, key)
    }
    if (item.children) data.children = item.children.map(node)
    return data
  }
  return jsonBytes({
    ...ordered(layout, 'theme'),
    tokens: ordered(layout.tokens, 'tokens'),
    background: ordered(layout.background, 'background'),
    root: node(layout.root),
  })
}

const nonIcons = new Set(
  'spacer divider text sensor label progress_bar page_indicator clock telemetry_badge soc_ring ring_gauge telemetry_gauge switcher_status'.split(
    ' ',
  ),
)
export function referenced(source: Theme, assets: Files) {
  const layout = structuredClone(source)
  const refs = new Set<string>()
  function add(raw?: string, media = false) {
    if (!raw || /^(none|default)$/i.test(raw)) return
    if (typeof raw !== 'string') throw new PackError('Invalid asset reference.')
    const name = safePath(
      raw
        .trim()
        .replaceAll('\\', '/')
        .replace(/^(?:\.\/|\/)+|\/+$/g, ''),
    )
    if (!media || (/\.[^/]+$/.test(name) && !name.endsWith('/frames.json'))) {
      refs.add(name)
      return
    }
    const folder = name.replace(/\/frames.json$/, '') + '/'
    const frameList = folder + 'frames.json'
    const bytes = assets.get(frameList)
    if (bytes) {
      refs.add(frameList)
      const list = record(parseJson(bytes)).frames
      if (Array.isArray(list) && list.length) {
        for (const frame of list) refs.add(safePath(folder + frame))
        return
      }
    }
    const matching = [...assets.keys()].filter((path) => path.startsWith(folder))
    if (!matching.length) throw new PackError('Missing animation: ' + folder)
    for (const path of matching) refs.add(path)
  }
  const bg = layout.background
  const type = bg.type.toLowerCase()
  if (!['image', 'bitmap', 'video'].includes(type)) delete bg.bitmapAsset
  if (!['gif', 'animated_gif'].includes(type)) delete bg.gifAsset
  if (type !== 'video') delete bg.videoAsset
  if (
    bg.videoAsset ||
    bg.gifAsset ||
    !['animated_frames', 'frames', 'frame_loop', 'sequence', 'gif', 'animated_gif', 'video'].includes(type)
  )
    delete bg.framesDir
  add(bg.bitmapAsset)
  add(bg.gifAsset || bg.videoAsset || bg.framesDir, true)
  function visit(n: LayoutNode) {
    if (n.type === 'panel' || nonIcons.has(n.kind?.toLowerCase() ?? '')) {
      delete n.icon
      delete n.animIcon
      delete n.bitmapAsset
    }
    add(n.style?.bgBitmapAsset)
    add(n.style?.bgAnimAsset, true)
    for (const font of [n.style?.fontFamily, n.indicator?.fontFamily])
      if (font && /\.[to]tf$/i.test(font)) add(font)
    add(n.icon)
    add(n.bitmapAsset)
    add(n.animIcon, true)
    n.children?.forEach(visit)
  }
  visit(layout.root)
  const files: Files = new Map()
  for (const name of [...refs].sort((a, b) => (a.toUpperCase() < b.toUpperCase() ? -1 : 1))) {
    const bytes = assets.get(name)
    if (!bytes) throw new PackError('Missing asset: ' + name)
    files.set(name, asset(name, bytes))
  }
  return { layout, files }
}

export function release(source: Theme, assets: Files, thumbnail: Buffer) {
  const { layout, files } = referenced(source, assets)
  const now = new Date().toISOString().slice(0, 19) + 'Z'
  layout.id = slug(layout.id)
  layout.createdAt ||= now
  layout.updatedAt = now
  layout.minAppVersion ||= '0.4.0'
  if (!layout.compatibleVersions?.length) layout.compatibleVersions = [layout.minAppVersion + '+']
  const bytes = layoutBytes(layout)
  const list: [string, Buffer][] = [
    ['layout.json', bytes],
    ['thumbnail.png', asset('thumbnail.png', thumbnail)],
    ...files,
  ]
  const entries = list.map(([path, data]) => ({ path, size: data.length, sha256: digest(data) }))
  const theme = {
    id: layout.id,
    name: layout.name.trim() || 'Custom Theme',
    author: layout.author.trim() || 'Gen5WStudio',
    version: layout.version.trim() || '1.0.0',
    revision: layout.revision,
    category: layout.category,
    description: layout.description?.trim() ?? '',
    minAppVersion: layout.minAppVersion,
    compatibleVersions: layout.compatibleVersions,
    formatVersion: layout.formatVersion,
    showSystemBar: layout.tokens.showSystemBar,
    speedUnit: layout.tokens.speedUnit,
    tempUnit: layout.tokens.tempUnit,
    createdAt: layout.createdAt,
    updatedAt: now,
    thumbnail: 'thumbnail.png',
    fileCount: entries.length,
    totalBytes: entries.reduce((n, f) => n + f.size, 0),
    studioVersion: metadata.version,
  }
  const manifest = { manifestVersion: 1, singleTheme: true, theme, files: entries }
  return {
    manifest,
    files: new Map<string, Buffer>([
      ['layout.json', bytes],
      ['manifest.json', jsonBytes(manifest)],
      ['thumbnail.png', thumbnail],
      ...files,
    ]),
  }
}
