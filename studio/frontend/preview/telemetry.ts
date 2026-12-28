import type { LayoutNode, ThemeTokens } from '../../shared/model.ts'
import { visible } from './visibility.ts'
import { clamp } from './layout.ts'

export const defaults: Record<string, string> = {
  'hv.soc': '78',
  'hv.range': '395',
  'hv.battery_temp_min': '22',
  'hv.health': '98',
  'hv.ready': '1',
  'hv.utility_mode': '0',
  'hv.v2l_active': '0',
  'hv.conditioning': '1',
  'hv.conditioning_active': '0',
  'conditioning.state': 'off',
  'battery12v.soc': '92',
  'gear.park': '1',
  parking_brake: '1',
  speed: '0',
  odometer: '18420',
  'steering.angle': '0',
  'pedal.accel': '0',
  'brake.pressure': '0',
  'driving.restricted': '0',
  charging: '0',
  'charging.remain_min': '0',
  outside_temp: '20',
  guide_lines: '0',
  'battery12v.saver': '1',
  'climate.auto_level': '1',
  'climate.rear_on': '0',
  'climate.rear_lock': '0',
  'climate.air_clean': '0',
  'climate.smart_vent': '1',
  'climate.auto_defog': '1',
  'climate.after_blow': '1',
  'climate.on': '1',
  'climate.auto': '1',
  'climate.driver_temp': '22.22',
  'climate.passenger_temp': '22.22',
  'climate.fan_speed': '3',
  'climate.vent_mode': '1',
  'climate.ac': '1',
  'climate.heat': '0',
  'climate.sync': '1',
  'climate.recirc': '0',
  'climate.front_defrost': '0',
  'climate.driver_only': '0',
  defogger: '0',
  wheel_heat: '0',
  'audio.muted': '0',
  'audio.volume': '16',
  'media.playing': '1',
  'media.title': 'Midnight City',
  'media.artist': 'M83',
  'media.album': "Hurry Up, We're Dreaming",
  'media.source': 'CarPlay',
  'media.progress': '62',
  'media.elapsed': '2:31',
  'media.duration': '4:03',
  'hev.average': '42.6',
  'hev.secondary': '48.2',
  'hev.secondary_label': 'Drive Avg',
  'profile.name': 'Driver 1',
  'profile.id': '1',
  'energy.drivetrain_kw': '12.4',
  'energy.climate_kw': '1.1',
  'energy.electronics_w': '340',
  'energy.care_kw': '0',
  'door.lock_state': '1',
  'door.any_open': '0',
  'trunk.open': '0',
  'hood.open': '0',
  'charge_door.open': '0',
  'sunroof.open': '0',
}
for (const corner of ['fl', 'fr', 'rl', 'rr']) {
  defaults['tyre.' + corner + '_psi'] = '36'
  defaults['tyre.' + corner + '_status'] = 'OK'
  defaults['door.' + corner] = defaults['window.' + corner] = '0'
}
for (const seat of ['driver', 'passenger', 'rear_left', 'rear_right']) {
  defaults['seat_heat.' + seat] = defaults['seat_vent.' + seat] = '0'
}
const aliases: Record<string, string> = {
  hv_soc: 'hv.soc',
  hv_ready: 'hv.ready',
  hv_utility_mode: 'hv.utility_mode',
  aux12v_soc: 'battery12v.soc',
  gear_park: 'gear.park',
  driving_restricted: 'driving.restricted',
  climate_temp_driver: 'climate.driver_temp',
  climate_temp_passenger: 'climate.passenger_temp',
  climate_fan: 'climate.fan_speed',
  volume: 'audio.volume',
  hv_range: 'hv.range',
  'media.state': 'media.playing',
  'media.has_art': 'media.playing',
}
function canonical(key: string) {
  if (key.startsWith('media_')) key = key.replace('_', '.')
  key = key
    .replace(/^(hv\.range|speed|odometer)_(mi|km|mph|kmh)$/, '$1')
    .replace(/^(outside_temp|hv\.battery_temp_min)_[cf]$/, '$1')
  return Object.hasOwn(aliases, key) ? aliases[key] : key
}
const switches: Record<string, string> = {
  'gear.park': 'DRIVE|PARK',
  parking_brake: 'RELEASED|EPB ON',
  moving: 'STOPPED|MOVING',
  charging: 'IDLE|CHARGING',
  'hv.plug_state': 'UNPLUGGED|PLUGGED',
  'hv.ready': 'STANDBY|READY',
  'hv.conditioning_active': 'IDLE|HEATING',
  'driving.restricted': 'OPEN|LOCKED',
  'audio.muted': 'ACTIVE|MUTED',
  'media.playing': 'PAUSED|PLAYING',
  'door.lock_state': 'UNLOCKED|LOCKED',
  'door.any_open': 'ALL CLOSED|DOOR OPEN',
}
const max: Record<string, number> = {
  'charging.remain_min': 600,
  'climate.fan_speed': 8,
  'climate.auto_level': 3,
  'climate.vent_mode': 10,
  'audio.volume': 45,
  'steering.angle': 540,
  'energy.drivetrain_kw': 250,
  'energy.climate_kw': 10,
  'energy.care_kw': 10,
  'energy.electronics_w': 1500,
}
const temps = new Set([
  'outside_temp',
  'hv.battery_temp_min',
  'climate.driver_temp',
  'climate.passenger_temp',
])
const paused: Record<string, string> = {
  'media.title': 'Not Playing',
  'media.artist': 'Tap to open media',
  'media.album': '',
  'media.source': 'Media',
  'media.progress': '0',
  'media.elapsed': '0:00',
  'media.duration': '--:--',
}
const toF = (v: number) => v * 1.8 + 32,
  toC = (v: number) => (v - 32) / 1.8
export function sensors(tokens: ThemeTokens, overrides: Record<string, string>) {
  const values = { ...defaults, ...overrides }
  for (const [key, value] of Object.entries(overrides)) {
    const k = canonical(key)
    if (k === key) continue
    if (/_(mph|mi)$/.test(key)) values[k] = String(Number(value) / 0.621371)
    else if (/_f$/.test(key)) values[k] = String(toC(Number(value)))
    else values[k] = value
  }
  const carUnit = values['climate.temp_unit']?.toUpperCase()
  const celsius = (carUnit === 'C' || carUnit === 'F' ? carUnit : tokens.tempUnit?.toUpperCase()) === 'C',
    mph = tokens.speedUnit === 'mph'
  for (const corner of ['fl', 'fr', 'rl', 'rr']) values['door.lock.' + corner] ??= values['door.lock_state']
  values['trunk.ptg_state'] ??= values['trunk.open']
  values.moving ??= String(Number(values['gear.park'] === '0' && +values.speed > 0))
  values['hv.plug_state'] ??= values.charging
  values['climate.temp_unit'] = celsius ? 'C' : 'F'
  values['hev.unit'] ??= mph ? 'MPG_US' : 'km/L'
  if (values['media.playing'] === '0') Object.assign(values, paused)
  function read(key: string, unit = '') {
    const k = canonical(key)
    const raw = Object.hasOwn(values, k) ? values[k] : ''
    let value = raw === '' ? NaN : Number(raw)
    let display = raw + unit,
      lo = k === 'steering.angle' ? -540 : 0,
      hi = max[k] ?? 100
    if (k === 'gear_speed' && !raw)
      display = +values['gear.park'] ? 'PARK' : +values.speed > 0 ? read('speed').display : 'DRIVE'
    else if (temps.has(k)) {
      const climate = k.startsWith('climate')
      ;[lo, hi] = climate
        ? celsius
          ? [17, 27]
          : [62, 82]
        : k === 'outside_temp'
          ? celsius
            ? [-30, 50]
            : [-20, 120]
          : celsius
            ? [-20, 60]
            : [0, 140]
      if (!celsius) value = toF(value)
      const suffix = (unit || '°C').replace(/[cf]$/i, celsius ? 'C' : 'F')
      display = (climate && celsius ? Math.round(value * 2) / 2 : Math.round(value)) + suffix
    } else if (['speed', 'odometer', 'hv.range'].includes(k)) {
      const imperial = /_(mph|mi)$/.test(key)
        ? true
        : /_(kmh|km)$/.test(key)
          ? false
          : /mph|^mi$/i.test(unit)
            ? true
            : /km/i.test(unit)
              ? false
              : mph
      if (imperial) value *= 0.621371
      hi =
        k === 'speed'
          ? imperial
            ? 120
            : 180
          : k === 'odometer'
            ? imperial
              ? 100000
              : 160000
            : imperial
              ? 350
              : 550
      display =
        Math.round(value) +
        ' ' +
        (unit || (k === 'speed' ? (imperial ? 'mph' : 'km/h') : imperial ? 'mi' : 'km'))
    } else if (['hev.average', 'hev.secondary'].includes(k)) {
      const u = unit || (mph ? 'mpg' : 'km/L')
      if (/l\/?100/i.test(u)) {
        value = value > 0 ? 235.215 / value : 0
        hi = 20
      } else if (/km\/?l/i.test(u)) {
        value *= 0.425144
        hi = 30
      } else hi = 60
      display = value.toFixed(1) + ' ' + u
    } else if (Object.hasOwn(switches, k)) {
      display = switches[k].split('|')[value] ?? raw
      hi = 1
    } else if (/^seat_(heat|vent)\./.test(k)) {
      hi = 3
      if (!unit) display = ['OFF', 'LOW', 'MED', 'HIGH'][value] ?? raw
    } else if (k === 'climate.fan_speed' && !unit) display = value > 0 ? 'LVL ' + raw : 'OFF'
    else if (k === 'charging.remain_min') display = value > 0 ? raw + (unit || 'm') : '--'
    else if (k.startsWith('door.lock.')) {
      display = value ? 'LOCKED' : 'UNLOCKED'
      hi = 1
    } else if (/^(door|window|trunk|hood|sunroof|charge_door)\./.test(k)) {
      display = value ? 'OPEN' : 'CLOSED'
      hi = 1
    } else if (
      /^(climate|hv)\.|^(defogger|wheel_heat)$/.test(k) &&
      !['hv.soc', 'hv.health', 'climate.vent_mode', 'climate.fan_speed', 'climate.auto_level'].includes(k) &&
      [0, 1].includes(value)
    ) {
      display = value ? 'ON' : 'OFF'
      hi = 1
    } else if (k.endsWith('.soc') || k === 'media.progress') display = raw + (unit || '%')
    else if (k.endsWith('_psi')) {
      display = raw + ' ' + (unit || 'psi')
      hi = 60
    } else if (k.startsWith('energy.')) display = raw + ' ' + (unit || (k.endsWith('_w') ? 'W' : 'kW'))
    return { raw: k === 'gear_speed' ? display : raw, display, value, lo, hi }
  }
  function format(n: LayoutNode, text?: string) {
    let temp = temps.has(canonical(n.telemetryKey ?? ''))
    const result = (text ?? '').replace(/\{([^{}]*)\}/g, (_, key: string) => {
      const k = key.trim() === 'value' ? n.telemetryKey : key.trim()
      if (!k) return ''
      if (temps.has(canonical(k))) temp = true
      return read(k, k === n.telemetryKey ? n.unit : undefined).display || '--'
    })
    return temp ? result.replace(/(?:°[CF])+/gi, celsius ? '°C' : '°F') : result
  }
  function gauge(n: LayoutNode) {
    const k = n.telemetryKey || 'hv.soc'
    const sensor = read(k, n.unit)
    let min = n.minValue ?? sensor.lo,
      max = n.maxValue ?? sensor.hi
    if (temps.has(canonical(k)) && celsius === max > (canonical(k).startsWith('climate.') ? 42 : 75)) {
      min = celsius ? toC(min) : toF(min)
      max = celsius ? toC(max) : toF(max)
    }
    return {
      label: sensor.display,
      fraction:
        max > min && Number.isFinite(sensor.value) ? clamp((sensor.value - min) / (max - min), 0, 1) : 0,
    }
  }
  function isVisible(n: LayoutNode) {
    return visible(n.visibleWhen, (key) => {
      const s = read(key)
      return s.raw && s.raw !== '--' ? s : undefined
    })
  }
  return { read, format, gauge, isVisible, values }
}
export type Sensors = ReturnType<typeof sensors>
