import { useCallback, useEffect, useState } from 'react'
import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  Inbox,
  Loader2,
  RefreshCw,
  ShieldCheck,
  Workflow,
  Wrench,
  XCircle,
} from 'lucide-react'
import ProposalSection from './ProposalSection'
import type { DecisionAction, HealingIncident, IncidentStatus } from './types'

const API_BASE = 'http://localhost:8080/api/webhook'
const POLL_INTERVAL_MS = 5000

type StatusFilter = 'ALL' | 'PENDING' | 'DONE'

const FILTERS: { key: StatusFilter; label: string; matches: (s: IncidentStatus) => boolean }[] = [
  { key: 'ALL', label: 'Alle', matches: () => true },
  { key: 'PENDING', label: 'Pending', matches: (s) => s === 'PENDING' },
  { key: 'DONE', label: 'Bearbeitet', matches: (s) => s !== 'PENDING' },
]

const STATUS_STYLES: Record<IncidentStatus, { label: string; className: string; icon: typeof Clock }> = {
  PENDING: { label: 'Pending', className: 'bg-amber-100 text-amber-800 ring-amber-200', icon: Clock },
  APPROVED: { label: 'Approved', className: 'bg-emerald-100 text-emerald-800 ring-emerald-200', icon: CheckCircle2 },
  RESOLVED_MANUALLY: { label: 'Selbst behoben', className: 'bg-sky-100 text-sky-800 ring-sky-200', icon: Wrench },
  REJECTED: { label: 'Rejected', className: 'bg-slate-200 text-slate-700 ring-slate-300', icon: XCircle },
  FAILED: { label: 'Fehlgeschlagen', className: 'bg-red-100 text-red-800 ring-red-200', icon: AlertTriangle },
}

const ACTION_LABELS: Record<DecisionAction, string> = {
  approve: 'Freigabe',
  'resolve-manually': 'Als selbst behoben markieren',
  reject: 'Verwerfen',
}

function StatusBadge({ status }: { status: IncidentStatus }) {
  const { label, className, icon: Icon } = STATUS_STYLES[status]
  return (
    <span className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-xs font-medium ring-1 ${className}`}>
      <Icon className="h-3 w-3" />
      {label}
    </span>
  )
}

export default function App() {
  const [incidents, setIncidents] = useState<HealingIncident[]>([])
  const [filter, setFilter] = useState<StatusFilter>('ALL')
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [pendingAction, setPendingAction] = useState<DecisionAction | null>(null)

  const fetchIncidents = useCallback(async () => {
    try {
      const res = await fetch(`${API_BASE}/incidents`)
      if (!res.ok) throw new Error(`HTTP ${res.status}`)
      const data: HealingIncident[] = await res.json()
      setIncidents(data)
      setError(null)
    } catch (e) {
      setError(`Backend nicht erreichbar (${e instanceof Error ? e.message : e})`)
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    fetchIncidents()
    const timer = setInterval(fetchIncidents, POLL_INTERVAL_MS)
    return () => clearInterval(timer)
  }, [fetchIncidents])

  const activeFilter = FILTERS.find((f) => f.key === filter)!
  const visibleIncidents = [...incidents]
    .filter((i) => activeFilter.matches(i.status))
    .sort((a, b) => b.timestamp.localeCompare(a.timestamp))
  const selected = incidents.find((i) => i.id === selectedId) ?? null

  // approve / resolve-manually schicken die ID des gewählten Vorschlags mit, reject nicht
  const decide = async (id: string, action: DecisionAction, proposalId?: string) => {
    setPendingAction(action)
    try {
      const res = await fetch(`${API_BASE}/incidents/${id}/${action}`, {
        method: 'POST',
        headers: proposalId ? { 'Content-Type': 'application/json' } : undefined,
        body: proposalId ? JSON.stringify({ proposal_id: proposalId }) : undefined,
      })
      if (!res.ok) {
        const body = await res.json().catch(() => null)
        throw new Error(body?.error ?? `HTTP ${res.status}`)
      }
      const updated: HealingIncident = await res.json()
      setIncidents((prev) => prev.map((i) => (i.id === id ? updated : i)))
      setError(null)
    } catch (e) {
      setError(`${ACTION_LABELS[action]} fehlgeschlagen (${e instanceof Error ? e.message : e})`)
    } finally {
      setPendingAction(null)
    }
  }

  return (
    <div className="flex h-screen flex-col bg-slate-100 text-slate-900">
      <header className="flex items-center justify-between border-b border-slate-200 bg-white px-6 py-3">
        <div className="flex items-center gap-2">
          <ShieldCheck className="h-6 w-6 text-indigo-600" />
          <h1 className="text-lg font-semibold">n8n Self-Healing Agent</h1>
          <span className="text-sm text-slate-500">· Human-in-the-Loop Review</span>
        </div>
        <button
          onClick={fetchIncidents}
          className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 px-3 py-1.5 text-sm hover:bg-slate-50"
        >
          <RefreshCw className="h-4 w-4" />
          Aktualisieren
        </button>
      </header>

      {error && (
        <div className="flex items-center gap-2 border-b border-red-200 bg-red-50 px-6 py-2 text-sm text-red-700">
          <AlertTriangle className="h-4 w-4" />
          {error}
        </div>
      )}

      <div className="flex min-h-0 flex-1">
        {/* LINKE SPALTE: Incident-Liste */}
        <aside className="flex w-80 shrink-0 flex-col border-r border-slate-200 bg-white">
          <div className="border-b border-slate-200 px-4 pt-3 pb-3">
            <div className="text-sm font-semibold text-slate-600">Incidents ({incidents.length})</div>
            <div className="mt-2 flex gap-1 rounded-lg bg-slate-100 p-1">
              {FILTERS.map((f) => {
                const count = incidents.filter((i) => f.matches(i.status)).length
                return (
                  <button
                    key={f.key}
                    onClick={() => setFilter(f.key)}
                    className={`flex-1 rounded-md px-2 py-1 text-xs font-medium transition-colors ${
                      filter === f.key ? 'bg-white text-slate-900 shadow-sm' : 'text-slate-500 hover:text-slate-800'
                    }`}
                  >
                    {f.label} <span className="text-slate-400">{count}</span>
                  </button>
                )
              })}
            </div>
          </div>
          <ul className="flex-1 overflow-y-auto">
            {loading && (
              <li className="flex items-center gap-2 px-4 py-6 text-sm text-slate-500">
                <Loader2 className="h-4 w-4 animate-spin" /> Lade Incidents…
              </li>
            )}
            {!loading && visibleIncidents.length === 0 && (
              <li className="flex flex-col items-center gap-2 px-4 py-10 text-center text-sm text-slate-500">
                <Inbox className="h-8 w-8 text-slate-300" />
                {incidents.length === 0 ? 'Noch keine Fehlerfälle eingegangen.' : 'Keine Incidents in diesem Filter.'}
              </li>
            )}
            {visibleIncidents.map((incident) => (
              <li key={incident.id}>
                <button
                  onClick={() => setSelectedId(incident.id)}
                  className={`w-full border-b border-slate-100 px-4 py-3 text-left transition-colors hover:bg-slate-50 ${
                    incident.id === selectedId ? 'border-l-4 border-l-indigo-500 bg-indigo-50' : 'border-l-4 border-l-transparent'
                  }`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="flex min-w-0 items-center gap-1.5 font-semibold">
                      <Workflow className="h-4 w-4 shrink-0 text-slate-400" />
                      <span className="truncate">{incident.workflow_name}</span>
                    </span>
                    <StatusBadge status={incident.status} />
                  </div>
                  <div className="mt-0.5 truncate pl-5.5 font-mono text-xs text-slate-400">{incident.workflow_id}</div>
                  <div className="mt-1 truncate pl-5.5 text-sm text-slate-600">{incident.failed_node}</div>
                  <div className="mt-0.5 pl-5.5 text-xs text-slate-400">
                    {new Date(incident.timestamp).toLocaleString('de-DE')}
                  </div>
                </button>
              </li>
            ))}
          </ul>
        </aside>

        {/* RECHTE SPALTE: Detailansicht */}
        <main className="min-w-0 flex-1 overflow-y-auto p-6">
          {!selected ? (
            <div className="flex h-full flex-col items-center justify-center gap-2 text-slate-400">
              <Workflow className="h-12 w-12" />
              <p>Wähle links einen Incident aus, um Details zu sehen.</p>
            </div>
          ) : (
            <div className="flex flex-col gap-4">
              <div className="flex items-start justify-between gap-4">
                <div className="min-w-0 flex-1 rounded-lg border border-red-200 bg-red-50 p-4">
                  <div className="flex items-center gap-2 text-base font-semibold text-red-900">
                    <Workflow className="h-4 w-4" />
                    {selected.workflow_name}
                  </div>
                  <div className="mt-1 flex items-center gap-2 text-sm font-semibold text-red-800">
                    <AlertTriangle className="h-4 w-4" />
                    Fehler in Node: <span className="font-mono">{selected.failed_node}</span>
                  </div>
                  <p className="mt-2 break-words font-mono text-sm text-red-700">{selected.error_message}</p>
                  <div className="mt-3 flex items-center gap-3 text-xs text-red-900/60">
                    <span>Workflow: {selected.workflow_id}</span>
                    <span>·</span>
                    <span>ID: {selected.id}</span>
                  </div>
                </div>

                <div className="flex shrink-0 flex-col items-end gap-2">
                  <StatusBadge status={selected.status} />
                  <button
                    onClick={() => decide(selected.id, 'reject')}
                    disabled={selected.status !== 'PENDING' || pendingAction !== null}
                    title="Keinen der Vorschläge verwenden"
                    className="inline-flex items-center gap-1.5 rounded-md border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    {pendingAction === 'reject' ? <Loader2 className="h-4 w-4 animate-spin" /> : <XCircle className="h-4 w-4" />}
                    Alle verwerfen
                  </button>
                </div>
              </div>

              {selected.status === 'FAILED' ? (
                <div className="rounded-lg border border-red-200 bg-white p-4 text-sm text-red-800">
                  <div className="flex items-center gap-2 font-semibold">
                    <AlertTriangle className="h-4 w-4" /> Die KI-Analyse ist fehlgeschlagen
                  </div>
                  <p className="mt-1 font-mono text-xs break-words">{selected.error}</p>
                </div>
              ) : (
                <ProposalSection
                  key={selected.id}
                  incident={selected}
                  busyAction={pendingAction}
                  onDecide={(action, proposalId) => decide(selected.id, action, proposalId)}
                />
              )}
            </div>
          )}
        </main>
      </div>
    </div>
  )
}
