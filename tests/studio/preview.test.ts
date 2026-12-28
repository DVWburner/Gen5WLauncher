import { strict as assert } from 'node:assert'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { adjustBounds, layout, pageTarget } from '../../studio/frontend/preview/layout.ts'
import { sensors } from '../../studio/frontend/preview/telemetry.ts'
import { color } from '../../studio/frontend/preview/paint.ts'
import type { Theme, LayoutNode } from '../../studio/shared/model.ts'

const stock: Theme = JSON.parse(readFileSync('android/app/assets/packs/default/layout.json', 'utf8'))
function render(root: LayoutNode, selected = '') {
  const state = sensors(stock.tokens, {})
  return layout({ ...stock, root }, {}, state.isVisible, selected)
}

test('stock launcher lays out exactly one page of the home carousel', () => {
  const first = render(stock.root)
  const pager = first.find((b) => b.node.layout === 'pager')!.node
  assert.ok(first.some((b) => b.node.kind === 'soc_ring'))
  assert.ok(first.some((b) => b.node.kind === 'clock'))
  const second = layout(stock, { [pager.id]: 1 }, () => true, '')
  assert.ok(second.some((b) => b.node === pager.children![1]))
  assert.ok(!second.some((b) => b.node === pager.children![0]))
  assert.ok(first.every((b) => Number.isFinite(b.x + b.y + b.w + b.h)))
})

test('nested freeform drag uses parent coordinates, respects padding, and keeps a minimum size', () => {
  const items = render({
    id: 'outer',
    layout: 'flex_col',
    paddingPx: [20],
    children: [
      {
        id: 'inner',
        layout: 'freeform',
        height: 400,
        paddingPx: [30, 15],
        children: [{ id: 'clock', kind: 'clock', bounds: [10, 50, 200, 120], marginPx: [10, 4, 10, 4] }],
      },
    ],
  })
  const clock = items[2]
  assert.deepEqual([clock.x, clock.y], [70, 89])
  assert.deepEqual(adjustBounds(clock, 60, 100, false), [70, 150, 200, 120])
  assert.deepEqual(adjustBounds(clock, 0, 999, false), [10, 242, 200, 120])
  assert.deepEqual(adjustBounds(clock, -500, 10, true), [10, 50, 20, 130])
})

test('grid spans consume cells and use the remaining slots', () => {
  const [, tall, wide, single] = render({
    id: 'grid',
    layout: 'grid',
    columns: 3,
    rows: 2,
    gapPx: 0,
    children: [{ id: 'tall', rowSpan: 2 }, { id: 'wide', colSpan: 2 }, { id: 'single' }],
  })
  assert.deepEqual([tall.h, wide.w, single.x, single.y], [720, 1280, 640, 360])
})

test('collapsed layers release space unless selected for editing', () => {
  const root = {
    id: 'rail',
    layout: 'flex_row',
    gapPx: 0,
    children: [
      { id: 'hidden', visibleWhen: 'charging', hideMode: 'collapse', width: 200 },
      { id: 'fixed', width: 100 },
      { id: 'flex', flexWeight: 1 },
    ],
  }
  const normal = render(root)
  assert.deepEqual(
    normal.map((b) => b.w),
    [1920, 100, 1820],
  )
  const selected = render(root, 'hidden')
  assert.ok(selected[1].hidden)
  assert.equal(selected.at(-1)?.w, 1620)
})

test('visibility rules accept numeric, display and boolean values and fail open on malformed input', () => {
  const { isVisible } = sensors(stock.tokens, { 'hv.soc': '30' })
  const show = (visibleWhen: string) => isVisible({ id: 'test', visibleWhen })
  assert.ok(show('gear.park == PARK AND (hv.soc <= 30 || moving)'))
  assert.ok(show('gear.park == true && gear.park == 1'))
  assert.ok(!show('!(hv.soc > 20) || charging'))
  assert.ok(!show("gear.park == 'drive'"))
  assert.ok(show('false && (charging'))
  assert.ok(show('false &&'))
  assert.ok(!show('unknown.key'))
})

test('visibility compares converted speed before display rounding', () => {
  const { isVisible } = sensors(stock.tokens, { speed: '56' })
  const show = (visibleWhen: string) => isVisible({ id: 'test', visibleWhen })
  assert.ok(show('speed_mph <= 35'))
  assert.ok(!show('speed_mph >= 35'))
  assert.ok(show('speed_mph == 34.796776'))
  assert.ok(show('speed_kmh == 56'))
})

test('visibility distinguishes missing albums from nonempty text and zero', () => {
  const paused = sensors(stock.tokens, { 'media.playing': '0' })
  const untitled = sensors(stock.tokens, { 'media.playing': '1', 'media.album': '' })
  const playing = sensors(stock.tokens, { 'media.playing': '1', 'media.album': 'Live' })
  const empty = { id: 'test', visibleWhen: "media.album == ''" }
  const present = { id: 'test', visibleWhen: "media.album != ''" }
  assert.ok(paused.isVisible(empty))
  assert.ok(!paused.isVisible(present))
  assert.ok(!paused.isVisible({ id: 'test', visibleWhen: 'media.album == 0' }))
  assert.ok(untitled.isVisible(empty))
  assert.ok(!untitled.isVisible(present))
  assert.ok(!playing.isVisible(empty))
  assert.ok(playing.isVisible(present))
})

test('live labels and gauge bounds convert temperature and distance together', () => {
  const sim = sensors(
    { ...stock.tokens, tempUnit: 'C', speedUnit: 'mph' },
    { speed: '100', 'climate.driver_temp': '20' },
  )
  assert.equal(
    sim.format({ id: 'x', telemetryKey: 'climate.driver_temp' }, '{value}°F • {speed}'),
    '20°C • 62 mph',
  )
  assert.equal(sim.read('speed_kmh').display, '100 km/h')
  const gauge = sim.gauge({ id: 't', telemetryKey: 'climate.driver_temp', minValue: 50, maxValue: 86 })
  assert.equal(gauge.label, '20°C')
  assert.ok(Math.abs(gauge.fraction - 0.5) < 0.00001)
  assert.equal(sim.gauge({ id: 't', telemetryKey: 'unknown' }).fraction, 0)
})

test('Android colors put the alpha channel first', () => {
  assert.equal(color('#FF38BDF8'), '#38BDF8FF')
  assert.equal(color('#0010B981'), '#10B98100')
  assert.equal(color('#808080'), '#808080')
})

test('page shortcuts skip non-swipeable pages and can open them explicitly by ID', () => {
  const pagers = [
    { id: 'main', children: [{ id: 'home' }, { id: 'maps', swipeEnabled: false }, { id: 'media' }] },
    { id: 'aux', children: [{ id: 'settings' }] },
  ]
  assert.deepEqual(pageTarget(pagers, {}, ''), ['main', 2])
  assert.deepEqual(pageTarget(pagers, {}, 'prev'), ['main', 2])
  assert.deepEqual(pageTarget(pagers, { main: 2 }, 'next'), ['main', 0])
  assert.deepEqual(pageTarget(pagers, {}, 'maps'), ['main', 1])
  assert.deepEqual(pageTarget(pagers, {}, 'settings'), ['aux', 0])
  assert.equal(pageTarget(pagers, {}, 'missing'), undefined)
})

test('sensor aliases update the same measurement, and the vehicle temperature setting overrides the pack', () => {
  const sim = sensors(
    { ...stock.tokens, tempUnit: 'C', speedUnit: 'mph' },
    { speed_mph: '40', outside_temp_f: '77', 'climate.temp_unit': 'F' },
  )
  assert.equal(sim.read('outside_temp').display, '77°F')
  assert.equal(sim.read('speed').display, '40 mph')
  assert.equal(sim.read('speed_kmh').display, '64 km/h')
})

test('the starter climate status labels fit inside their shortcut buttons', () => {
  const boxes = render(stock.root)
  for (const id of ['cp_auto_s', 'cp_ac_s', 'cp_seat_s', 'cp_def_s']) {
    const status = boxes.find((b) => b.node.id === id)!
    assert.ok(status.y + status.h <= status.parent!.y + status.parent!.h + 1e-6, id)
  }
})

test('dock columns center fixed icon and label groups in the available space', () => {
  const [, dock, icon, label] = render({
    id: 'root',
    layout: 'flex_row',
    children: [
      {
        id: 'dock',
        layout: 'flex_col',
        height: 124,
        gapPx: 8,
        style: { verticalAlign: 'center' },
        children: [
          { id: 'icon', kind: 'icon', height: 42 },
          { id: 'label', kind: 'text', height: 30 },
        ],
      },
    ],
  })
  assert.equal(dock.y, (720 - 124) / 2)
  assert.equal(icon.y - dock.y, 22)
  assert.equal(label.y - icon.y - icon.h, 8)
  assert.equal(dock.y + dock.h - label.y - label.h, 22)
})

test('explicit panel alignment overrides style without double-counting weighted space', () => {
  const root: LayoutNode = {
    id: 'container',
    layout: 'flex_col',
    verticalAlign: 'bottom',
    style: { verticalAlign: 'center' },
    paddingPx: [10],
    children: [{ id: 'button', height: 60, marginPx: [4, 5] }],
  }
  assert.equal(render(root)[1].y, 645)
  root.children!.unshift({ id: 'space', flexWeight: 1 })
  assert.equal(render(root)[2].y, 645)
})
