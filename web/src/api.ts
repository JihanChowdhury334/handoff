export const CITY_METRES = 10_000

export type Point = { x: number; y: number }

export type Courier = Point & {
  id: string
  name: string
  status: 'IDLE' | 'OFFERED' | 'BUSY'
}

export type OrderStatus = 'WAITING' | 'OFFERED' | 'ASSIGNED' | 'PICKED_UP' | 'DELIVERED'

/** An order still on its way, as the live stream describes it. */
export type LiveOrder = {
  id: string
  status: OrderStatus
  pickup: Point
  dropoff: Point
  courierId: string | null
  ageSeconds: number
}

export type Order = Omit<LiveOrder, 'ageSeconds'> & {
  createdAt: string
  assignedAt: string | null
  pickedUpAt: string | null
  deliveredAt: string | null
}

export type Snapshot = { couriers: Courier[]; orders: LiveOrder[] }

export type OrderEvent = {
  eventId: string
  orderId: string
  type: 'PLACED' | 'OFFERED' | 'DECLINED' | 'EXPIRED' | 'ABANDONED' | 'ASSIGNED' | 'PICKED_UP' | 'DELIVERED'
  courierId: string | null
  at: string
  millisSincePlaced: number
}

export type Minute = {
  minute: string
  placed: number
  assigned: number
  delivered: number
  averageAssignSeconds: number | null
  averageDeliverySeconds: number | null
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`/api/v1${path}`, init)
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new Error(problem?.detail ?? `The server answered ${response.status}`)
  }
  return response.json()
}

/** The caller keeps the key and reuses it to retry, so a retry can never place a second order. */
export function placeOrder(key: string, pickup: Point, dropoff: Point): Promise<Order> {
  return request('/orders', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key },
    body: JSON.stringify({ pickup, dropoff }),
  })
}

export const getOrder = (id: string) => request<Order>(`/orders/${id}`)

export const getStats = () => request<Minute[]>('/stats')
