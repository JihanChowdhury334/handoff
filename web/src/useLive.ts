import { useEffect, useState } from 'react'
import type { OrderEvent, Snapshot } from './api'

const FEED_LENGTH = 40

/** Follows the server's live stream. EventSource reconnects by itself, and the next snapshot is complete. */
export function useLive() {
  const [snapshot, setSnapshot] = useState<Snapshot | null>(null)
  const [events, setEvents] = useState<OrderEvent[]>([])
  const [connected, setConnected] = useState(true)

  useEffect(() => {
    const source = new EventSource('/api/v1/stream')
    source.addEventListener('open', () => setConnected(true))
    source.addEventListener('error', () => setConnected(false))
    source.addEventListener('snapshot', (message) => setSnapshot(JSON.parse(message.data)))
    source.addEventListener('event', (message) => {
      const event: OrderEvent = JSON.parse(message.data)
      setEvents((previous) =>
        previous.some((e) => e.eventId === event.eventId) ? previous : [event, ...previous].slice(0, FEED_LENGTH),
      )
    })
    return () => source.close()
  }, [])

  return { snapshot, events, connected }
}
