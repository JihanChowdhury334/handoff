import { expect, test } from 'vitest'
import { between, describe as describeEvent, duration, orderName } from './format'

test('formats durations', () => {
  expect(duration(9.4)).toBe('9s')
  expect(duration(59.6)).toBe('1m 00s')
  expect(duration(125)).toBe('2m 05s')
})

test('names orders by the start of their id', () => {
  expect(orderName('a1b2c3d4')).toBe('#A1B2')
})

test('stops at the reported position instead of overshooting', () => {
  const from = { x: 0, y: 10 }
  const to = { x: 100, y: 10 }
  expect(between(from, to, 0.25)).toEqual({ x: 25, y: 10 })
  expect(between(from, to, 3)).toEqual(to)
})

test('says how long a delivery took', () => {
  const event = { eventId: 'e', orderId: 'o', courierId: 'c', at: '', millisSincePlaced: 61_000 }
  expect(describeEvent({ ...event, type: 'DELIVERED' }, 'Courier 3')).toBe('delivered in 1m 01s')
  expect(describeEvent({ ...event, type: 'DECLINED' }, 'Courier 3')).toBe('declined by Courier 3')
})
