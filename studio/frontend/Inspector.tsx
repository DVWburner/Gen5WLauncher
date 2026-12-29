import { useId, useState } from 'react'
import type { LayoutNode, Theme } from '../shared/model.ts'
import c from './presets.ts'
import { animationFolders } from './preview/media.ts'
import { find, layouts, parent, walk, move, separateWidget, buildNode } from './tree.ts'

type Attr = string | number | number[] | boolean | undefined
type Edit = (change: (theme: Theme) => void, id?: string) => void
type Section = 'layer' | 'style' | 'action' | 'animation' | 'indicator' | 'theme' | 'tokens' | 'background'
const sections: Record<Section, string> = {
  layer:
    'id layout kind title subtitle pageTitle bounds width height flexWeight horizontalAlign verticalAlign marginPx paddingPx columns rows colSpan rowSpan gapPx swipeEnabled showDots visibleWhen hideMode telemetryKey unit minValue maxValue orientation showText wrapText maxLines icon animIcon bitmapAsset scaleType badgeText',
  style:
    'transparent opacity bgColor bgEndColor gradientAngle pressedColor borderColor borderWidthPx cornerRadiusPx accentColor textColor subTextColor textAlign verticalAlign titleSizePx subtitleSizePx fontFamily fontWeight fontItalic iconSizePx iconTint paddingPx bgBitmapAsset bgAnimAsset bgAnimFps bgDimAlpha',
  action:
    'type cmd package class intentAction extraKey extraType extraVal extraIntKey extraIntValue fallbackPackage fallbackClass',
  animation: 'pressScale enterDelayMs enterDurationMs idleEffect idleSpeed idleIntensity',
  indicator:
    'mode align activeFillColor inactiveFillColor activeBorderColor inactiveBorderColor activeTextColor inactiveTextColor fontFamily fontWeight fontItalic textSizePx cornerRadiusPx borderWidthPx gapPx padXPx padYPx dotWidthPx dotHeightPx activeDotWidthPx',
  theme:
    'name id author category description version revision minAppVersion compatibleVersions referenceWidth referenceHeight',
  tokens:
    'speedUnit tempUnit soundMode showSystemBar cornerRadiusPx accentColor okColor warnColor dangerColor',
  background:
    'type primaryColor secondaryColor accentColor secondaryAccentColor dimColor bitmapAsset framesDir gifAsset videoAsset fps speed',
}
const booleans = 'transparent fontItalic showText wrapText swipeEnabled showDots showSystemBar'.split(' ')
const numbers =
  'revision referenceWidth referenceHeight width height flexWeight columns rows colSpan rowSpan minValue maxValue maxLines opacity gradientAngle bgAnimFps bgDimAlpha extraIntValue pressScale enterDelayMs enterDurationMs idleSpeed idleIntensity speed fps'.split(
    ' ',
  )
const choices: Record<string, string[]> = {
  layout: layouts,
  kind: c.widgetKinds,
  category: c.themeCategories,
  speedUnit: ['mph', 'kmh'],
  tempUnit: ['F', 'C'],
  soundMode: ['system', 'soft', 'off'],
  orientation: ['horizontal', 'vertical'],
  scaleType: ['fit', 'cover'],
  textAlign: ['left', 'center', 'right'],
  verticalAlign: ['top', 'center', 'bottom'],
  horizontalAlign: ['left', 'center', 'right'],
  idleEffect: c.idleEffects,
  align: ['left', 'center', 'right'],
  mode: ['dots', 'numbers', 'pills', 'none'],
  hideMode: ['hidden', 'collapse'],
  fontWeight: ['normal', 'bold', 'light', 'medium'],
  extraType: ['string', 'int', 'boolean', 'float'],
}
const label = (k: string) =>
  k
    .replace(/([A-Z])/g, ' $1')
    .replace(/^./, (a) => a.toUpperCase())
    .replace(/ Px$/, ' (px)')
function Field({
  name,
  value,
  set,
  options,
  suggestions,
}: {
  name: string
  value: Attr
  set: (v: Attr) => void
  options?: string[]
  suggestions?: string[]
}) {
  const id = useId()
  const current = String(value ?? '')
  const common = { id, 'aria-label': label(name) }
  const number = numbers.includes(name) || name.endsWith('Px')
  const vec = ['bounds', 'paddingPx', 'marginPx'].includes(name)
  const color = /Color$|Tint$/.test(name)
  return (
    <div className="field">
      <label htmlFor={id}>{label(name)}</label>
      {vec ? (
        <div className="flex gap-1">
          {(name === 'bounds' ? ['X', 'Y', 'W', 'H'] : ['L', 'T', 'R', 'B']).map((key, i) => (
            <input
              key={key}
              aria-label={label(name) + ' ' + key}
              title={key}
              type="number"
              placeholder={key}
              value={Array.isArray(value) ? (value[i] ?? '') : ''}
              onChange={(e) => {
                const v = Array.isArray(value)
                  ? [...value]
                  : name === 'bounds'
                    ? [0, 0, 200, 100]
                    : [0, 0, 0, 0]
                v[i] = Number(e.target.value)
                set(v)
              }}
            />
          ))}
        </div>
      ) : booleans.includes(name) ? (
        <select
          {...common}
          value={current}
          onChange={(e) => set(e.target.value === '' ? undefined : e.target.value === 'true')}
        >
          <option value="">Default</option>
          <option value="true">On</option>
          <option value="false">Off</option>
        </select>
      ) : options ? (
        <select {...common} value={current} onChange={(e) => set(e.target.value || undefined)}>
          <option value="">Default</option>
          {Array.from(new Set([current, ...options]))
            .filter(Boolean)
            .map((x) => (
              <option key={x}>{x}</option>
            ))}
        </select>
      ) : (
        <div className="flex items-center gap-1">
          {color && (
            <input
              type="color"
              aria-label={'Pick ' + label(name)}
              value={/^#([\da-f]{2})?[\da-f]{6}$/i.test(current) ? '#' + current.slice(-6) : '#000000'}
              onChange={(e) =>
                set('#' + (current.length === 9 ? current.slice(1, 3) : 'FF') + e.target.value.slice(1))
              }
            />
          )}
          <input
            {...common}
            list={suggestions ? id + '-values' : undefined}
            value={current}
            type={number ? 'number' : 'text'}
            step="any"
            placeholder="Default"
            onChange={(e) =>
              set(number ? (e.target.value === '' ? undefined : Number(e.target.value)) : e.target.value)
            }
          />
          {suggestions && (
            <datalist id={id + '-values'}>
              {suggestions.map((x) => (
                <option key={x} value={x} />
              ))}
            </datalist>
          )}
        </div>
      )}
    </div>
  )
}
export function Inspector({
  theme,
  node,
  assets,
  edit,
  select,
  showTheme,
}: {
  theme: Theme
  node: LayoutNode
  assets: string[]
  edit: Edit
  select: (id: string) => void
  showTheme: boolean
}) {
  const [error, fail] = useState('')
  const container = parent(theme.root, node.id)
  const list: Section[] = showTheme
    ? ['theme', 'background', 'tokens']
    : ['layer', 'style', 'action', 'animation', 'indicator']
  function target(t: Theme, key: Section, create = false) {
    if (key === 'theme') return t
    if (key === 'background' || key === 'tokens') return t[key]
    const n = find(t.root, node.id)!
    if (key === 'layer') return n
    if (create && !n[key]) Object.assign(n, { [key]: key === 'action' ? { type: 'none' } : {} })
    return n[key] ?? {}
  }
  return (
    <div className="inspector">
      {error && <p role="alert">{error}</p>}
      {!showTheme && container && (
        <details>
          <summary>Organize layer</summary>
          <label>
            Move to panel
            <select
              value={container.id}
              onChange={(e) => {
                edit((t) => move(t.root, node.id, e.target.value))
                select(e.target.value)
              }}
            >
              {walk(theme.root)
                .filter((p) => p.layout && !find(node, p.id) && (p.layout !== 'pager' || node.layout))
                .map((p) => (
                  <option key={p.id}>{p.id}</option>
                ))}
            </select>
          </label>
          <div className="row wrap">
            <button
              onClick={() => {
                const group = buildNode('flex_col')
                Object.assign(group, {
                  bounds: node.bounds,
                  width: node.width,
                  height: node.height,
                  flexWeight: node.flexWeight,
                  children: [
                    { ...node, bounds: undefined, width: undefined, height: undefined, flexWeight: 1 },
                  ],
                })
                edit((t) => {
                  const a = find(t.root, container.id)!.children!
                  a[a.findIndex((n) => n.id === node.id)] = group
                }, group.id)
              }}
            >
              Wrap in panel
            </button>
            {!node.layout && (
              <button
                onClick={() => {
                  const group = separateWidget(node)
                  edit((t) => {
                    const a = find(t.root, container.id)!.children!
                    a[a.findIndex((n) => n.id === node.id)] = group
                  })
                }}
              >
                Break apart
              </button>
            )}
          </div>
        </details>
      )}
      {list.map((s) => (
        <details key={s} open={s === list[0]}>
          <summary>{s === 'layer' ? (node.layout ? 'Panel' : 'Widget') : label(s)}</summary>
          {s === 'action' && (
            <>
              <select
                aria-label="Action preset"
                value=""
                onChange={(e) => {
                  const a = c.actionPresets[Number(e.target.value)]
                  edit((t) => {
                    const n = find(t.root, node.id)!
                    n.action = { type: a.actionType, cmd: a.cmd }
                    if (a.defaultIcon) n.icon = a.defaultIcon
                    if (a.defaultTitle) n.title = a.defaultTitle
                    if (a.defaultSubtitle) n.subtitle = a.defaultSubtitle
                    if (a.defaultSensorKey) n.telemetryKey = a.defaultSensorKey
                  })
                }}
              >
                <option value="" disabled>
                  Apply a preset…
                </option>
                {c.actionPresets.map((a, i) => (
                  <option key={i} disabled={a.isHeader} value={i}>
                    {a.display}
                  </option>
                ))}
              </select>
              {node.action?.type === 'launch_search' && (
                <details>
                  <summary>App search help</summary>
                  <p className="whitespace-pre-line">{c.appSearchHelpText}</p>
                </details>
              )}
            </>
          )}
          {sections[s].split(' ').map((name) => {
            if (
              s === 'layer' &&
              (node.layout
                ? [
                    'kind',
                    'title',
                    'subtitle',
                    'badgeText',
                    'bitmapAsset',
                    'icon',
                    'animIcon',
                    'wrapText',
                    'maxLines',
                    'showText',
                    'unit',
                    'minValue',
                    'maxValue',
                    'scaleType',
                    'telemetryKey',
                    'orientation',
                  ]
                : ['layout', 'columns', 'rows', 'gapPx', 'pageTitle', 'swipeEnabled', 'showDots']
              ).includes(name)
            )
              return null
            const v = (target(theme, s) as Record<string, Attr>)[name]
            const options =
              name === 'type'
                ? s === 'background'
                  ? [...c.backgroundTypes, 'video']
                  : [
                      ...new Set([
                        ...c.actionPresets.map((a) => a.actionType),
                        'launch',
                        'intent',
                        'root_start',
                        'root_service',
                      ]),
                    ]
                : choices[name]
            const suggestions =
              name === 'telemetryKey'
                ? c.telemetrySensors.map((t) => t.key).filter(Boolean)
                : name === 'fontFamily'
                  ? [...c.fontPresets, ...assets.filter((a) => /\.(ttf|otf)$/i.test(a))]
                  : name === 'framesDir'
                    ? animationFolders(assets)
                    : name.endsWith('Asset') || ['icon', 'animIcon'].includes(name)
                      ? assets.filter((a) => !a.startsWith('anim/'))
                      : undefined
            function change(value: Attr) {
              fail('')
              if (name === 'id' && s === 'layer') {
                if (typeof value !== 'string' || !value || find(theme.root, value)) {
                  fail('Choose a unique layer ID.')
                  return
                }
              }
              edit(
                (t) => {
                  const obj = target(t, s, true)
                  if (value === undefined) Reflect.deleteProperty(obj, name)
                  else
                    Reflect.set(
                      obj,
                      name,
                      name === 'compatibleVersions'
                        ? String(value)
                            .split(',')
                            .map((x) => x.trim())
                        : value,
                    )
                  if (name === 'telemetryKey') {
                    const sensor = c.telemetrySensors.find((x) => x.key === value)
                    if (sensor)
                      Object.assign(obj, {
                        minValue: sensor.defaultMin,
                        maxValue: sensor.defaultMax,
                        unit: sensor.defaultUnit,
                      })
                  }
                  if (name === 'id' && s === 'layer') {
                    for (const layer of walk(t.root))
                      if (layer.action?.type === 'goto_page' && layer.action.cmd === node.id)
                        layer.action.cmd = String(value)
                  }
                },
                name === 'id' && s === 'layer' ? String(value) : undefined,
              )
            }
            return (
              <div key={name}>
                {name === 'visibleWhen' && (
                  <select
                    aria-label="Visibility preset"
                    value=""
                    onChange={(e) => change(c.visibilityPresets[Number(e.target.value)].expression)}
                  >
                    <option value="" disabled>
                      Visibility preset…
                    </option>
                    {c.visibilityPresets.map((p, i) => (
                      <option key={i} value={i}>
                        {p.display}
                      </option>
                    ))}
                  </select>
                )}
                <Field name={name} value={v} options={options} suggestions={suggestions} set={change} />
              </div>
            )
          })}
        </details>
      ))}
    </div>
  )
}
