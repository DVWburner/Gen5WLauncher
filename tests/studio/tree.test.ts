import test from 'node:test'
import assert from 'node:assert/strict'
import {
  buildNode,
  copyNode,
  insert,
  move,
  remapPages,
  reveal,
  validate,
  walk,
} from '../../studio/frontend/tree.ts'
import stock from '../../android/app/assets/packs/default/layout.json' with { type: 'json' }
import type { Theme } from '../../studio/shared/model.ts'
test('moving a layer between pages reveals it and cannot introduce cycles', () => {
  const tree = buildNode('pager')
  const [a, b] = tree.children!
  const card = buildNode('Now playing')
  insert(a, card)
  const before = walk(tree).length
  move(tree, card.id, b.id)
  assert.equal(walk(tree).length, before)
  assert.equal(reveal(tree, card.id)[tree.id], 1)
  move(tree, b.id, card.id)
  assert.equal(tree.children?.length, 2)
  const clone = copyNode(card)
  insert(b, clone)
  assert.equal(new Set(walk(tree).map((n) => n.id)).size, walk(tree).length)
})
test('stock IDs are unique and duplicate IDs are rejected', () => {
  const theme = structuredClone(stock) as Theme
  validate(theme)
  theme.root.children![0].id = theme.root.id
  assert.throws(() => validate(theme), /unique/)
})

test('open pager pages follow their IDs across reorders, including implicit first pages', () => {
  const before = buildNode('pager')
  const nested = buildNode('pager')
  insert(before.children![1], nested)
  const after = structuredClone(before)
  after.children!.reverse()
  after.children![0].children![0].children!.reverse()
  const pages = { [before.id]: 1 }
  assert.deepEqual(remapPages(before, after, pages), { [before.id]: 0, [nested.id]: 1 })
  after.children!.shift()
  assert.deepEqual(remapPages(before, after, pages), {})
})

test('reordering, reparenting and rejected moves keep the same layer data', () => {
  const root = buildNode('pager')
  const [left, right] = root.children!
  const text = buildNode('text')
  const icon = buildNode('icon')
  insert(left, text)
  insert(left, icon)
  const original = structuredClone(root)
  move(root, text.id, root.id)
  move(root, left.id, left.id)
  move(root, root.id, right.id)
  assert.deepEqual(root, original)
  move(root, text.id, left.id, 1)
  assert.deepEqual(left.children, [icon, text])
  move(root, text.id, right.id)
  assert.deepEqual(left.children, [icon])
  assert.deepEqual(right.children, [text])
  move(root, text.id, left.id, 0)
  assert.deepEqual(root, original)
})
