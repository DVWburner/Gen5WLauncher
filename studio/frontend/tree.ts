import type { LayoutNode, Theme } from '../shared/model.ts'
import catalog from './presets.ts'

export function walk(root: LayoutNode): LayoutNode[] {
  const nodes: LayoutNode[] = []
  function visit(node: LayoutNode) {
    nodes.push(node)
    node.children?.forEach(visit)
  }
  visit(root)
  return nodes
}
export function searchTree(root: LayoutNode, matches: (node: LayoutNode) => boolean): LayoutNode | undefined {
  if (matches(root)) return root
  for (const child of root.children ?? []) {
    const match = searchTree(child, matches)
    if (match) return match
  }
}
export function find(root: LayoutNode, id: string) {
  return searchTree(root, (n) => n.id === id)
}
export function setBounds(theme: Theme, id: string, bounds: number[]) {
  const node = find(theme.root, id)
  if (!node) return
  node.bounds = bounds
  if (node.width != null) node.width = bounds[2]
  if (node.height != null) node.height = bounds[3]
}
export function parent(root: LayoutNode, id: string) {
  return searchTree(root, (n) => !!n.children?.some((child) => child.id === id))
}
function childSlot(root: LayoutNode, id: string) {
  const siblings = parent(root, id)?.children
  if (!siblings) return
  return { siblings, index: siblings.findIndex((child) => child.id === id) }
}
export function reveal(root: LayoutNode, id: string) {
  const pages: Record<string, number> = {}
  function visit(node: LayoutNode): boolean {
    if (node.id === id) return true
    const index = node.children?.findIndex(visit) ?? -1
    if (index < 0) return false
    if (node.layout === 'pager') pages[node.id] = index
    return true
  }
  visit(root)
  return pages
}
export function remapPages(before: LayoutNode, after: LayoutNode, pages: Record<string, number>) {
  const active = new Map(
    walk(before)
      .filter((n) => n.layout === 'pager')
      .map((n) => [n.id, n.children?.[pages[n.id] ?? 0]?.id]),
  )
  const mapped: Record<string, number> = {}
  for (const n of walk(after)) {
    if (n.layout !== 'pager' || !n.children?.length) continue
    const index = n.children.findIndex((page) => page.id === active.get(n.id))
    if (index >= 0) mapped[n.id] = index
    else if (pages[n.id] && n.children.length > 1) mapped[n.id] = Math.min(pages[n.id], n.children.length - 1)
  }
  return mapped
}
export const layouts = ['freeform', 'flex_row', 'flex_col', 'grid', 'pager']
export const composites = ['EV hero', 'Action tile', 'Quick action', 'Now playing', 'Mini player']
export function copyNode(node: LayoutNode) {
  const clone = structuredClone(node)
  for (const n of walk(clone)) n.id = (n.kind || n.layout || 'node') + '_' + crypto.randomUUID().slice(0, 8)
  return clone
}
export function buildNode(kind: string) {
  const index = composites.indexOf(kind)
  if (index >= 0) return copyNode(catalog.panels[index])
  const panel = layouts.includes(kind)
  const node: LayoutNode = panel
    ? {
        type: 'panel',
        layout: kind,
        id: '',
        children: [],
        gapPx: 8,
        ...(kind === 'grid' ? { columns: 3, rows: 2 } : {}),
      }
    : {
        id: '',
        kind,
        type: 'widget',
        title: kind === 'text' ? 'Text' : kind.replaceAll('_', ' '),
        style: { textColor: '#FFFFFFFF', titleSizePx: 28 },
      }
  if (['icon', 'tile', 'action_pill'].includes(kind)) node.icon = 'icons/apps.svg'
  if (['telemetry_badge', 'progress_bar', 'soc_ring'].includes(kind))
    Object.assign(node, { telemetryKey: 'hv.soc', minValue: 0, maxValue: 100, unit: '%', title: '{value}' })
  if (kind === 'clock') delete node.title
  if (kind === 'pager') node.children = [buildNode('freeform'), buildNode('freeform')]
  return copyNode(node)
}
export function insert(container: LayoutNode, node: LayoutNode, index?: number) {
  if (container.layout === 'freeform')
    node.bounds ??= [32, 32, node.width || 360, node.height || (node.layout ? 240 : 110)]
  else if (container.layout !== 'grid' && !node.flexWeight && !node.width && !node.height) node.flexWeight = 1
  const children = (container.children ??= [])
  children.splice(index ?? children.length, 0, node)
}
export function accepts(panel: LayoutNode, node: LayoutNode) {
  return !!panel.layout && (panel.layout !== 'pager' || !!node.layout)
}

export function moveTargets(root: LayoutNode, node: LayoutNode) {
  const panels: LayoutNode[] = []
  function visit(panel: LayoutNode) {
    if (panel.id === node.id) return
    if (accepts(panel, node)) panels.push(panel)
    panel.children?.forEach(visit)
  }
  visit(root)
  return panels
}

export function move(root: LayoutNode, id: string, to: string, index?: number) {
  const source = childSlot(root, id)
  if (!source) return
  const node = source.siblings[source.index]
  const dest = find(root, to)
  if (!dest || !accepts(dest, node) || find(node, to)) return
  source.siblings.splice(source.index, 1)
  insert(dest, node, index)
}

export function replaceLayer(root: LayoutNode, id: string, replacement?: LayoutNode) {
  const slot = childSlot(root, id)
  if (!slot) return
  if (replacement) slot.siblings[slot.index] = replacement
  else slot.siblings.splice(slot.index, 1)
}

export function wrapInPanel(node: LayoutNode): LayoutNode {
  return {
    ...buildNode('flex_col'),
    bounds: node.bounds,
    width: node.width,
    height: node.height,
    flexWeight: node.flexWeight,
    children: [{ ...node, bounds: undefined, width: undefined, height: undefined, flexWeight: 1 }],
  }
}
export function validate(theme: Theme) {
  if (!theme?.root || !theme.background || !theme.tokens || !theme.id || !theme.name)
    throw Error('A theme needs an ID, name, root, background and tokens.')
  const ids = new Set<string>()
  for (const node of walk(theme.root)) {
    if (!node.id || ids.has(node.id))
      throw Error('Every layer needs a unique ID. Check ' + (node.id || 'the unnamed layer') + '.')
    ids.add(node.id)
  }
  return theme
}

export function separateWidget(node: LayoutNode) {
  const {
    kind,
    style,
    id,
    width,
    height,
    flexWeight,
    colSpan,
    rowSpan,
    bounds,
    marginPx,
    animation,
    action,
    visibleWhen,
    hideMode,
  } = node
  const ring = ['soc_ring', 'telemetry_gauge'].includes(kind || '')
  const panel = buildNode(
    kind === 'ev_hero'
      ? 'EV hero'
      : ring
        ? 'flex_col'
        : kind === 'action_pill'
          ? 'Quick action'
          : 'Action tile',
  )
  if (ring) {
    panel.style = { paddingPx: [16, 14, 16, 14] }
    panel.horizontalAlign = 'center'
    panel.children = [
      {
        ...buildNode('soc_ring'),
        telemetryKey: node.telemetryKey || 'hv.soc',
        minValue: node.minValue,
        maxValue: node.maxValue,
        unit: node.unit,
        style: {
          transparent: true,
          iconSizePx: style?.iconSizePx ?? 96,
          accentColor: style?.accentColor ?? '#FF38BDF8',
        },
      },
      {
        ...buildNode('text'),
        title: node.title ?? 'Sensor',
        style: {
          transparent: true,
          fontWeight: 'bold',
          titleSizePx: style?.titleSizePx ?? 18,
          textAlign: 'center',
          textColor: style?.textColor ?? '#FFF1F5F9',
        },
      },
    ]
  } else if (kind !== 'ev_hero') {
    const elements = walk(panel)
    const icon = elements.find((n) => n.kind === 'icon')!
    if (node.icon) icon.icon = node.icon
    const text = elements.filter((n) => n.kind === 'text')
    text[0].title = node.title ?? 'Action'
    if (text[1]) text[1].title = node.subtitle ?? ''
    else if (node.subtitle)
      parent(panel, text[0].id)!.children!.push({ ...buildNode('text'), title: node.subtitle })
  }
  return {
    ...panel,
    id,
    width,
    height,
    flexWeight,
    colSpan,
    rowSpan,
    bounds,
    marginPx,
    animation,
    action: action ?? panel.action,
    visibleWhen,
    hideMode,
    style: { ...panel.style, ...style },
  }
}
