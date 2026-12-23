import { useCallback, useEffect, useState } from 'react'
import { CityMap } from './CityMap'
import { OrderDetail } from './OrderDetail'
import { getStats, placeOrder, type Minute, type OrderEvent, type Point, type Snapshot } from './api'
import { describe, duration, orderName } from './format'
import { useLive } from './useLive'

type Draft = { key: string; pickup: Point | null; dropoff: Point | null }

const newDraft = (): Draft => ({ key: crypto.randomUUID(), pickup: null, dropoff: null })

export function App() {
  const { snapshot, events, connected } = useLive()
  const [selected, setSelected] = useState<string | null>(null)
  const [draft, setDraft] = useState<Draft | null>(null)
  const [error, setError] = useState<string | null>(null)

  const submit = useCallback(async (order: Draft) => {
    setError(null)
    try {
      const placed = await placeOrder(order.key, order.pickup!, order.dropoff!)
      setDraft(null)
      setSelected(placed.id)
    } catch (e) {
      setError(e instanceof Error ? e.message : 'The order could not be placed')
    }
  }, [])

  const addPoint = (point: Point) => {
    if (!draft || draft.dropoff) return
    const next = draft.pickup ? { ...draft, dropoff: point } : { ...draft, pickup: point }
    setDraft(next)
    if (next.dropoff) void submit(next)
  }

  const cancel = () => {
    setDraft(null)
    setError(null)
  }

  return (
    <main>
      <section className="city">
        <CityMap
          snapshot={snapshot}
          selected={selected}
          draftPickup={draft?.pickup ?? null}
          placing={draft !== null && !draft.dropoff}
          onPlace={addPoint}
          onSelect={setSelected}
        />
        {!connected && <p className="banner" role="status">Lost the live connection. Reconnecting…</p>}
        {connected && snapshot?.couriers.length === 0 && (
          <p className="banner" role="status">No couriers are online. Start the simulator to see some.</p>
        )}
      </section>

      <aside>
        <header>
          <h1>Handoff</h1>
          <p>Live dispatch in a simulated city</p>
        </header>

        <Legend snapshot={snapshot} />

        <section className="place">
          {draft === null ? (
            <button onClick={() => { setSelected(null); setDraft(newDraft()) }}>Place an order</button>
          ) : (
            <>
              <p role="status">
                {error ?? (draft.dropoff ? 'Placing the order…' : draft.pickup ? 'Now click the drop-off.' : 'Click the pickup on the map.')}
              </p>
              {error && <button onClick={() => submit(draft)}>Try again</button>}
              <button className="quiet" onClick={cancel}>Cancel</button>
            </>
          )}
        </section>

        {selected && <OrderDetail id={selected} events={events} onClose={() => setSelected(null)} />}
        <Averages />
        <Feed events={events} snapshot={snapshot} onSelect={setSelected} />
      </aside>
    </main>
  )
}

/** Explains the map's symbols and counts them at the same time. */
function Legend({ snapshot }: { snapshot: Snapshot | null }) {
  const couriers = (status: string) => snapshot?.couriers.filter((c) => c.status === status).length ?? 0
  const orders = (...statuses: string[]) => snapshot?.orders.filter((o) => statuses.includes(o.status)).length ?? 0
  const rows = [
    ['pickup', 'Orders with no courier yet', orders('WAITING', 'OFFERED')],
    ['pickup taken', 'Orders awaiting pickup', orders('ASSIGNED')],
    ['dropoff', 'Orders on the way', orders('PICKED_UP')],
    ['courier idle', 'Couriers free', couriers('IDLE')],
    ['courier offered', 'Couriers deciding', couriers('OFFERED')],
    ['courier busy', 'Couriers on a job', couriers('BUSY')],
  ] as const
  return (
    <dl className="legend">
      {rows.map(([symbol, label, count]) => (
        <div key={label}>
          <dt><i className={symbol} aria-hidden />{label}</dt>
          <dd>{count}</dd>
        </div>
      ))}
    </dl>
  )
}

function Averages() {
  const [minutes, setMinutes] = useState<Minute[]>([])
  useEffect(() => {
    const load = () => getStats().then(setMinutes, () => { /* The banner already reports a lost connection. */ })
    void load()
    const timer = setInterval(load, 3000)
    return () => clearInterval(timer)
  }, [])

  const recent = minutes.slice(-5)
  const total = (field: 'assigned' | 'delivered') => recent.reduce((sum, m) => sum + m[field], 0)
  const average = (field: 'averageAssignSeconds' | 'averageDeliverySeconds', weight: 'assigned' | 'delivered') =>
    total(weight) === 0
      ? 'none yet'
      : duration(recent.reduce((sum, m) => sum + (m[field] ?? 0) * m[weight], 0) / total(weight))

  return (
    <section className="averages">
      <h2>Last five minutes</h2>
      <p><strong>{total('delivered')}</strong> delivered</p>
      <p><strong>{average('averageAssignSeconds', 'assigned')}</strong> to find a courier</p>
      <p><strong>{average('averageDeliverySeconds', 'delivered')}</strong> to deliver</p>
    </section>
  )
}

function Feed({ events, snapshot, onSelect }: {
  events: OrderEvent[]
  snapshot: Snapshot | null
  onSelect: (id: string) => void
}) {
  const names = new Map(snapshot?.couriers.map((c) => [c.id, c.name]))
  return (
    <section className="feed">
      <h2>Events</h2>
      <ol>
        {events.map((event) => (
          <li key={event.eventId}>
            <button onClick={() => onSelect(event.orderId)}>
              <b>{orderName(event.orderId)}</b> {describe(event, names.get(event.courierId ?? '') ?? 'a courier')}
            </button>
          </li>
        ))}
      </ol>
    </section>
  )
}
