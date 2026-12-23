import { useEffect, useRef } from 'react'
import { CITY_METRES, type Courier, type LiveOrder, type Point, type Snapshot } from './api'
import { between } from './format'

const SNAPSHOT_MS = 1000
const BLOCK_METRES = 500

type Props = {
  snapshot: Snapshot | null
  selected: string | null
  draftPickup: Point | null
  placing: boolean
  onPlace: (point: Point) => void
  onSelect: (orderId: string | null) => void
}

type Motion = { from: Map<string, Point>; startedAt: number }

export function CityMap({ snapshot, selected, draftPickup, placing, onPlace, onSelect }: Props) {
  const canvas = useRef<HTMLCanvasElement>(null)
  const motion = useRef<Motion>({ from: new Map(), startedAt: 0 })
  const latest = useRef({ snapshot, selected, draftPickup })

  // Each new snapshot starts couriers from wherever they are drawn now.
  if (latest.current.snapshot !== snapshot) {
    motion.current = {
      from: new Map(latest.current.snapshot?.couriers.map((c) => [c.id, drawnAt(c, motion.current)])),
      startedAt: performance.now(),
    }
  }
  latest.current = { snapshot, selected, draftPickup }

  useEffect(() => {
    const element = canvas.current!
    const context = element.getContext('2d')!
    const colours = readColours(element)
    let background: HTMLCanvasElement | null = null
    let frame = 0

    const resize = () => {
      const size = element.clientWidth * devicePixelRatio
      if (size > 0 && (background === null || element.width !== size)) {
        element.width = element.height = size
        background = drawStreets(size, colours)
      }
    }
    const observer = new ResizeObserver(resize)
    observer.observe(element)

    const draw = () => {
      if (background) {
        context.drawImage(background, 0, 0)
        const { snapshot, selected, draftPickup } = latest.current
        drawCity(context, colours, snapshot, selected, draftPickup, motion.current)
      }
      frame = requestAnimationFrame(draw)
    }
    resize()
    draw()
    return () => {
      cancelAnimationFrame(frame)
      observer.disconnect()
    }
  }, [])

  const click = (event: React.MouseEvent) => {
    const box = canvas.current!.getBoundingClientRect()
    const point = {
      x: Math.round(((event.clientX - box.left) / box.width) * CITY_METRES),
      y: Math.round((1 - (event.clientY - box.top) / box.height) * CITY_METRES),
    }
    if (placing) {
      onPlace({ x: clamp(point.x), y: clamp(point.y) })
    } else {
      onSelect(nearestOrder(snapshot, point))
    }
  }

  return (
    <canvas
      ref={canvas}
      className={placing ? 'map placing' : 'map'}
      onClick={click}
      role="img"
      aria-label={`City map with ${snapshot?.couriers.length ?? 0} couriers and ${snapshot?.orders.length ?? 0} orders under way`}
    />
  )
}

const clamp = (value: number) => Math.min(CITY_METRES, Math.max(0, value))

function drawnAt(courier: Courier, motion: Motion): Point {
  const from = motion.from.get(courier.id)
  return from ? between(from, courier, (performance.now() - motion.startedAt) / SNAPSHOT_MS) : courier
}

function nearestOrder(snapshot: Snapshot | null, point: Point): string | null {
  let best: string | null = null
  let distance = 300
  for (const order of snapshot?.orders ?? []) {
    const courier = snapshot?.couriers.find((c) => c.id === order.courierId)
    for (const spot of [order.pickup, order.dropoff, courier]) {
      if (spot && Math.hypot(spot.x - point.x, spot.y - point.y) < distance) {
        distance = Math.hypot(spot.x - point.x, spot.y - point.y)
        best = order.id
      }
    }
  }
  return best
}

type Colours = Record<'land' | 'street' | 'park' | 'ink' | 'waiting' | 'offered' | 'busy' | 'idle', string>

function readColours(element: Element): Colours {
  const style = getComputedStyle(element)
  const names = ['land', 'street', 'park', 'ink', 'waiting', 'offered', 'busy', 'idle'] as const
  return Object.fromEntries(names.map((n) => [n, style.getPropertyValue(`--${n}`).trim()])) as Colours
}

/** Streets never change, so they are drawn once per size. */
function drawStreets(size: number, colours: Colours): HTMLCanvasElement {
  const layer = document.createElement('canvas')
  layer.width = layer.height = size
  const context = layer.getContext('2d')!
  context.fillStyle = colours.street
  context.fillRect(0, 0, size, size)
  const blocks = CITY_METRES / BLOCK_METRES
  const block = size / blocks
  const parks = new Set(['4,3', '5,3', '4,4', '5,4', '15,12', '15,13', '9,16', '10,16', '11,16', '2,14', '17,5'])
  for (let column = 0; column < blocks; column++) {
    for (let row = 0; row < blocks; row++) {
      // Every fifth street is an avenue, drawn wider.
      const left = block * (column % 5 === 0 ? 0.13 : 0.05)
      const top = block * (row % 5 === 0 ? 0.13 : 0.05)
      context.fillStyle = parks.has(`${column},${row}`) ? colours.park : colours.land
      context.fillRect(column * block + left, row * block + top, block - left, block - top)
    }
  }
  return layer
}

function drawCity(
  context: CanvasRenderingContext2D,
  colours: Colours,
  snapshot: Snapshot | null,
  selected: string | null,
  draftPickup: Point | null,
  motion: Motion,
) {
  const size = context.canvas.width
  const unit = size / 1000
  const place = (p: Point): [number, number] => [(p.x / CITY_METRES) * size, (1 - p.y / CITY_METRES) * size]
  const couriers = new Map(snapshot?.couriers.map((c) => [c.id, { ...c, ...drawnAt(c, motion) }]))
  const orders = snapshot?.orders ?? []

  /** Routes follow the streets: along x first, then y. */
  const route = (from: Point, to: Point) => {
    context.beginPath()
    context.moveTo(...place(from))
    context.lineTo(...place({ x: to.x, y: from.y }))
    context.lineTo(...place(to))
    context.stroke()
  }

  context.lineJoin = 'round'
  for (const order of orders) {
    const courier = order.courierId ? couriers.get(order.courierId) : undefined
    const focused = order.id === selected
    context.globalAlpha = selected && !focused ? 0.15 : 1
    context.lineWidth = unit * (focused ? 4 : 2)
    if (courier) {
      const target = order.status === 'PICKED_UP' ? order.dropoff : order.pickup
      context.strokeStyle = order.status === 'OFFERED' ? colours.offered : colours.busy
      context.setLineDash(order.status === 'PICKED_UP' ? [] : [unit * 6, unit * 5])
      route(courier, target)
    }
    if (focused && order.status !== 'PICKED_UP') {
      context.setLineDash([])
      context.globalAlpha = 0.35
      route(order.pickup, order.dropoff)
    }
  }
  context.setLineDash([])

  for (const order of orders) {
    const focused = order.id === selected
    context.globalAlpha = selected && !focused ? 0.2 : 1
    if (order.status !== 'PICKED_UP') {
      drawPickup(context, place(order.pickup), unit * (focused ? 11 : 7), colours, order)
    }
    if (order.status === 'PICKED_UP' || focused) {
      drawDropoff(context, place(order.dropoff), unit * (focused ? 9 : 5), colours)
    }
  }

  for (const courier of couriers.values()) {
    const carrying = orders.some((o) => o.id === selected && o.courierId === courier.id)
    context.globalAlpha = selected && !carrying ? 0.3 : 1
    context.beginPath()
    context.arc(...place(courier), unit * (carrying ? 10 : 6.5), 0, Math.PI * 2)
    context.fillStyle = courier.status === 'BUSY' ? colours.busy : courier.status === 'OFFERED' ? colours.offered : colours.land
    context.fill()
    context.lineWidth = unit * 2.2
    context.strokeStyle = courier.status === 'IDLE' ? colours.idle : colours.ink
    context.stroke()
  }

  context.globalAlpha = 1
  if (draftPickup) {
    drawPickup(context, place(draftPickup), unit * 11, colours, null)
  }
}

/** A square with a dark edge. Waiting orders are filled, so the ones nobody has taken stand out. */
function drawPickup(
  context: CanvasRenderingContext2D,
  [x, y]: [number, number],
  radius: number,
  colours: Colours,
  order: LiveOrder | null,
) {
  context.beginPath()
  context.rect(x - radius, y - radius, radius * 2, radius * 2)
  context.fillStyle = order?.status === 'ASSIGNED' ? colours.land : colours.waiting
  context.fill()
  context.lineWidth = radius * 0.3
  context.strokeStyle = colours.ink
  context.stroke()
}

function drawDropoff(context: CanvasRenderingContext2D, [x, y]: [number, number], radius: number, colours: Colours) {
  context.beginPath()
  context.moveTo(x, y - radius * 1.3)
  context.lineTo(x + radius * 1.3, y)
  context.lineTo(x, y + radius * 1.3)
  context.lineTo(x - radius * 1.3, y)
  context.closePath()
  context.fillStyle = colours.ink
  context.fill()
}
