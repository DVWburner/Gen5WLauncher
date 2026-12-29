import { Fragment, useRef, useState } from 'react'
import {
  AppWindow,
  Armchair,
  BatteryCharging,
  Car,
  Check,
  CircleUser,
  Disc3,
  Fan,
  House,
  LayoutGrid,
  MonitorSmartphone,
  Music,
  Navigation,
  Play,
  Power,
  Radio,
  Search,
  SearchX,
  Settings,
  SkipBack,
  SkipForward,
  Snowflake,
  Store,
  Thermometer,
  Volume2,
  Wind,
  Zap,
  type LucideIcon,
} from 'lucide-react'
import catalog from '../presets.ts'
import { find } from '../tree.ts'
import type { Studio } from '../useStudio.ts'

type Preset = (typeof catalog.actionPresets)[number]
type Group = { name: string; live: boolean; items: Preset[] }

const icons: Record<string, LucideIcon> = {
  'icons/apps.svg': LayoutGrid,
  'icons/ev.svg': Zap,
  'icons/climate.svg': Snowflake,
  'icons/projection.svg': MonitorSmartphone,
  'icons/navi.svg': Navigation,
  'icons/stock.svg': AppWindow,
  'icons/power.svg': Power,
  'icons/settings.svg': Settings,
  'icons/home.svg': House,
  'icons/play.svg': Play,
  'icons/skip_next.svg': SkipForward,
  'icons/skip_prev.svg': SkipBack,
  'icons/disc.svg': Disc3,
  'icons/radio.svg': Radio,
  'icons/media.svg': Music,
  'icons/store.svg': Store,
  'icons/car.svg': Car,
  'icons/temp.svg': Thermometer,
  'icons/defrost.svg': Wind,
  'icons/fan.svg': Fan,
  'icons/user.svg': CircleUser,
  'icons/seat.svg': Armchair,
  'icons/steering.svg': Car,
  'icons/volume.svg': Volume2,
  'icons/battery.svg': BatteryCharging,
}

function groupPresets() {
  const groups: Group[] = [{ name: '', live: false, items: [] }]
  for (const preset of catalog.actionPresets) {
    if (!preset.isHeader) {
      groups[groups.length - 1].items.push(preset)
      continue
    }
    const header = preset.display.replace(/─/g, '').trim()
    const live = header.startsWith('LIVE CAR CONTROLS')
    const name = header
      .replace(/^LIVE CAR CONTROLS — /, '')
      .toLowerCase()
      .replace(/\b(ev|ac|hvac)\b/g, (word) => word.toUpperCase())
      .replace(/^./, (letter) => letter.toUpperCase())
    groups.push({ name, live, items: [] })
  }
  return groups
}
const groups = groupPresets()

export function ActionPresets({ s }: { s: Studio }) {
  const [query, search] = useState('')
  const [category, select] = useState('')
  const resultList = useRef<HTMLElement>(null)
  const term = query.trim().toLowerCase()
  const matches = groups.map((group) => ({
    ...group,
    items: group.items.filter((p) =>
      [p.display, p.cmd, p.actionType].some((text) => text.toLowerCase().includes(term)),
    ),
  }))
  const results = matches.filter((group) => group.items.length && (!category || category === group.name))
  const total = matches.reduce((sum, group) => sum + group.items.length, 0)
  const count = category ? (results[0]?.items.length ?? 0) : total
  const action = s.node?.action

  function apply(preset: Preset) {
    s.edit((theme) => {
      const node = find(theme.root, s.node!.id)!
      node.action = { type: preset.actionType, cmd: preset.cmd }
      if (preset.defaultIcon) node.icon = preset.defaultIcon
      if (preset.defaultTitle) node.title = preset.defaultTitle
      if (preset.defaultSubtitle) node.subtitle = preset.defaultSubtitle
      if (preset.defaultSensorKey) node.telemetryKey = preset.defaultSensorKey
    })
    s.open(undefined)
  }

  function filter(name: string, total: number) {
    return (
      <button
        aria-label={name || 'All presets'}
        aria-pressed={category === name}
        disabled={!!name && !total}
        onClick={() => select(name)}
      >
        {name || 'All presets'}
        <span>{total}</span>
      </button>
    )
  }

  return (
    <>
      <div className="row preset-search">
        <Search aria-hidden />
        <input
          ref={(input) => {
            if (input) input.autofocus = true
          }}
          aria-label="Search presets"
          placeholder="Search by name, command or type"
          value={query}
          onKeyDown={(event) => {
            if (event.key === 'ArrowDown' && !event.nativeEvent.isComposing) {
              event.preventDefault()
              resultList.current?.querySelector('button')?.focus()
            }
          }}
          onChange={(event) => search(event.target.value)}
        />
        <span role="status">
          {count} {count === 1 ? 'preset' : 'presets'}
        </span>
      </div>
      <div className="preset-browser">
        <nav aria-label="Preset categories">
          {filter('', total)}
          {matches.map(
            ({ name, live, items }, index) =>
              name && (
                <Fragment key={name}>
                  {live && !matches[index - 1]?.live && <h3>Live car controls</h3>}
                  {filter(name, items.length)}
                </Fragment>
              ),
          )}
        </nav>
        <section ref={resultList} className="preset-results" aria-label="Presets" key={category + ':' + term}>
          {results.map((group) => (
            <div key={group.name}>
              {group.name && <h3>{group.name}</h3>}
              <div className="preset-grid">
                {group.items.map((preset) => {
                  const Icon = icons[preset.defaultIcon] ?? LayoutGrid
                  const current = action?.type === preset.actionType && (action.cmd ?? '') === preset.cmd
                  return (
                    <button
                      key={preset.display}
                      aria-label={preset.display}
                      aria-current={current}
                      onClick={() => apply(preset)}
                    >
                      <Icon aria-hidden />
                      <span>
                        {preset.display}
                        <code>{preset.cmd || preset.actionType}</code>
                      </span>
                      {current && <Check className="ml-auto" aria-hidden />}
                    </button>
                  )
                })}
              </div>
            </div>
          ))}
          {!count && (
            <div className="preset-empty">
              <SearchX size={28} aria-hidden />
              <h3>No matching presets</h3>
              <button
                onClick={() => {
                  search('')
                  select('')
                }}
              >
                Reset filters
              </button>
            </div>
          )}
        </section>
      </div>
    </>
  )
}
