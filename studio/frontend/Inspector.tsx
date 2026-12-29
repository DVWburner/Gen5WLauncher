import { useId, useState } from 'react'
import {
  AlignStartVertical,
  AlignCenterVertical,
  AlignEndVertical,
  AlignStartHorizontal,
  AlignCenterHorizontal,
  AlignEndHorizontal,
  ChevronRight,
  Layers,
  type LucideIcon,
} from 'lucide-react'
import type { LayoutNode, Theme } from '../shared/model.ts'
import { panelProperties, themeGroups, widgetProperties, type Section } from './inspectorGroups.ts'
import c from './presets.ts'
import { animationFolders } from './preview/media.ts'
import {
  find,
  layouts,
  parent,
  walk,
  move,
  moveTargets,
  separateWidget,
  replaceLayer,
  wrapInPanel,
} from './tree.ts'

type Attr = string | number | number[] | boolean | undefined
type Edit = (change: (theme: Theme) => void, id?: string) => void
const alignmentIcons = {
  horizontalAlign: [AlignStartVertical, AlignCenterVertical, AlignEndVertical],
  verticalAlign: [AlignStartHorizontal, AlignCenterHorizontal, AlignEndHorizontal],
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
const fieldLabels: Record<string, string> = {
  width: 'Layout Width',
  height: 'Layout Height',
  cmd: 'Command',
  bgColor: 'Fill Color',
  bgEndColor: 'Gradient End',
  bgBitmapAsset: 'Background Image',
  bgAnimAsset: 'Animated Background',
  bgAnimFps: 'Frame Rate (fps)',
  bgDimAlpha: 'Dim Opacity',
  animIcon: 'Animated Icon',
  colSpan: 'Column Span',
  enterDelayMs: 'Delay (ms)',
  enterDurationMs: 'Duration (ms)',
}
const label = (k: string) =>
  fieldLabels[k] ??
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
  alignment,
}: {
  name: string
  value: Attr
  set: (v: Attr) => void
  options?: string[]
  suggestions?: string[]
  alignment?: LucideIcon[]
}) {
  const id = useId()
  const current = String(value ?? '')
  const common = { id, 'aria-label': label(name) }
  const number = numbers.includes(name) || name.endsWith('Px')
  const vec = ['bounds', 'paddingPx', 'marginPx'].includes(name)
  const color = /Color$|Tint$/.test(name)
  if (alignment && options && (!current || options.includes(current))) {
    const horizontal = name === 'horizontalAlign'
    const axis = horizontal ? 'Horizontal' : 'Vertical'
    return (
      <div className="field" role="group" aria-label={axis + ' alignment'}>
        <span>{axis}</span>
        <div className="alignment">
          {options.map((option, i) => {
            const Icon = alignment[i]
            const active = current === option
            const title = 'Align ' + (!horizontal && option === 'center' ? 'middle' : option)
            return (
              <button
                key={option}
                aria-label={title}
                aria-pressed={active}
                title={active ? title + ' · Click to reset' : title}
                onClick={() => set(active ? undefined : option)}
              >
                <Icon aria-hidden />
              </button>
            )
          })}
        </div>
      </div>
    )
  }
  if (vec) {
    const bounds = name === 'bounds'
    const sides = bounds ? ['X', 'Y', 'W', 'H'] : ['Left', 'Top', 'Right', 'Bottom']
    return (
      <fieldset className="vector">
        <legend>{bounds ? 'Freeform bounds' : label(name)}</legend>
        <div className="property-pair">
          {sides.map((key, i) => (
            <label key={key}>
              {key}
              <input
                aria-label={label(name) + ' ' + key}
                type="number"
                placeholder="–"
                value={Array.isArray(value) ? (value[i] ?? '') : ''}
                onChange={(e) => {
                  const v = Array.isArray(value) ? [...value] : bounds ? [0, 0, 200, 100] : [0, 0, 0, 0]
                  v[i] = Number(e.target.value)
                  set(v)
                }}
              />
            </label>
          ))}
        </div>
      </fieldset>
    )
  }
  return (
    <div className={suggestions || name === 'description' ? 'field stacked' : 'field'}>
      <label htmlFor={id}>{name === 'id' ? 'ID' : label(name)}</label>
      {booleans.includes(name) ? (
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
            title={suggestions || name === 'description' ? current : undefined}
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
  const groups = showTheme ? themeGroups : node.layout ? panelProperties : widgetProperties
  function target(t: Theme, key: Section, create = false) {
    if (key === 'theme') return t
    if (key === 'background' || key === 'tokens') return t[key]
    const n = create ? find(t.root, node.id)! : node
    if (key === 'layer') return n
    if (create && !n[key]) Object.assign(n, { [key]: key === 'action' ? { type: 'none' } : {} })
    return n[key] ?? {}
  }
  function field(s: Section, name: string) {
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
      <>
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
        <Field
          alignment={
            s === 'layer' && (name === 'horizontalAlign' || name === 'verticalAlign')
              ? alignmentIcons[name]
              : undefined
          }
          name={name}
          value={v}
          options={options}
          suggestions={suggestions}
          set={change}
        />
      </>
    )
  }
  return (
    <div className="inspector">
      {error && <p role="alert">{error}</p>}
      {groups.map(({ source: s, title, icon: Icon, open, rows }) => (
        <details key={title} className="property-section" open={open}>
          <summary>
            <Icon aria-hidden />
            {title}
            <ChevronRight aria-hidden />
          </summary>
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
          {rows.map((row) =>
            Array.isArray(row) ? (
              <div className="property-pair" key={row[0]}>
                {field(s, row[0])}
                {field(s, row[1])}
              </div>
            ) : (
              <div key={row}>{field(s, row)}</div>
            ),
          )}
        </details>
      ))}
      {!showTheme && container && (
        <details className="property-section">
          <summary>
            <Layers aria-hidden />
            Organize layer
            <ChevronRight aria-hidden />
          </summary>
          <label className="field">
            Move to panel
            <select
              value={container.id}
              onChange={(e) => {
                edit((t) => move(t.root, node.id, e.target.value))
                select(e.target.value)
              }}
            >
              {moveTargets(theme.root, node).map((p) => (
                <option key={p.id}>{p.id}</option>
              ))}
            </select>
          </label>
          <div className="row wrap">
            <button
              onClick={() => {
                const group = wrapInPanel(node)
                edit((t) => replaceLayer(t.root, node.id, group), group.id)
              }}
            >
              Wrap in panel
            </button>
            {!node.layout && (
              <button
                onClick={() => {
                  const group = separateWidget(node)
                  edit((t) => replaceLayer(t.root, node.id, group))
                }}
              >
                Break apart
              </button>
            )}
          </div>
        </details>
      )}
    </div>
  )
}
