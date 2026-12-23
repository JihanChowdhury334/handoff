import type { OrderEvent, Point } from './api'

export const orderName = (id: string) => `#${id.slice(0, 4).toUpperCase()}`

export function duration(seconds: number): string {
  const whole = Math.round(seconds)
  return whole < 60 ? `${whole}s` : `${Math.floor(whole / 60)}m ${String(whole % 60).padStart(2, '0')}s`
}

export function describe(event: OrderEvent, courier: string): string {
  switch (event.type) {
    case 'PLACED':
      return 'placed'
    case 'OFFERED':
      return `offered to ${courier}`
    case 'DECLINED':
      return `declined by ${courier}`
    case 'EXPIRED':
      return `not answered by ${courier}`
    case 'ABANDONED':
      return `taken back from ${courier}`
    case 'ASSIGNED':
      return `accepted by ${courier}`
    case 'PICKED_UP':
      return `picked up by ${courier}`
    case 'DELIVERED':
      return `delivered in ${duration(event.millisSincePlaced / 1000)}`
  }
}

/** The position a fraction of the way between two reports, so couriers glide instead of jumping. */
export function between(from: Point, to: Point, fraction: number): Point {
  const t = Math.min(1, Math.max(0, fraction))
  return { x: from.x + (to.x - from.x) * t, y: from.y + (to.y - from.y) * t }
}
