import { useEffect, useState } from 'react'
import { getOrder, type Order, type OrderEvent } from './api'
import { duration, orderName } from './format'

type Props = { id: string; events: OrderEvent[]; onClose: () => void }

export function OrderDetail({ id, events, onClose }: Props) {
  const [order, setOrder] = useState<Order | null>(null)
  const latestEvent = events.find((e) => e.orderId === id)?.eventId

  // Reload whenever the stream mentions this order.
  useEffect(() => {
    let current = true
    getOrder(id).then((o) => current && setOrder(o), () => current && setOrder(null))
    return () => { current = false }
  }, [id, latestEvent])

  const steps: [string, string | null | undefined][] = [
    ['Placed', order?.createdAt],
    ['Courier accepted', order?.assignedAt],
    ['Picked up', order?.pickedUpAt],
    ['Delivered', order?.deliveredAt],
  ]
  return (
    <section className="detail">
      <h2>Order {orderName(id)}</h2>
      <button className="quiet" onClick={onClose}>Close</button>
      <ol>
        {steps.map(([label, at]) => (
          <li key={label} className={at ? 'done' : ''}>
            {label}
            <span>{at && order ? `+${duration((Date.parse(at) - Date.parse(order.createdAt)) / 1000)}` : ''}</span>
          </li>
        ))}
      </ol>
    </section>
  )
}
