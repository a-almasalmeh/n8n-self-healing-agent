import { useState, type ReactNode } from 'react'
import { Bot, CheckCircle2, Cloud, ListChecks, Loader2, Stethoscope, Workflow, Wrench } from 'lucide-react'
import DiffView from './DiffView'
import type { DecisionAction, HealingIncident, RepairProposal } from './types'

type Mode = 'manual' | 'automatic'

interface Props {
  incident: HealingIncident
  busyAction: DecisionAction | null
  onDecide: (action: DecisionAction, proposalId: string) => void
}

function DiagnosisBox({ incident }: { incident: HealingIncident }) {
  const external = incident.cause_location === 'EXTERNAL'
  return (
    <div className="rounded-lg border border-slate-200 bg-white p-4">
      <div className="flex flex-wrap items-center gap-2">
        <Stethoscope className="h-4 w-4 text-indigo-600" />
        <span className="font-semibold">Diagnose der KI</span>
        <span
          className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-xs font-medium ring-1 ${
            external ? 'bg-amber-100 text-amber-800 ring-amber-200' : 'bg-indigo-100 text-indigo-800 ring-indigo-200'
          }`}
        >
          {external ? <Cloud className="h-3 w-3" /> : <Workflow className="h-3 w-3" />}
          {external ? 'Ursache außerhalb des Workflows' : 'Ursache im Workflow'}
        </span>
      </div>
      <p className="mt-2 text-sm text-slate-700">{incident.diagnosis}</p>
      {external && (
        <p className="mt-2 text-xs text-amber-800">
          Dieser Fehler lässt sich nicht durch Ändern des Workflows beheben. Die Vorschläge enthalten deshalb nur eine
          Anleitung.
        </p>
      )}
    </div>
  )
}

function ProposalCard({
  proposal,
  active,
  chosenLabel,
  onSelect,
}: {
  proposal: RepairProposal
  active: boolean
  chosenLabel: string | null
  onSelect: () => void
}) {
  return (
    <button
      onClick={onSelect}
      className={`flex flex-col rounded-lg border p-4 text-left transition-colors ${
        active ? 'border-indigo-500 bg-indigo-50 ring-2 ring-indigo-200' : 'border-slate-200 bg-white hover:border-slate-300'
      }`}
    >
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-semibold tracking-wide text-slate-400 uppercase">Vorschlag {proposal.position}</span>
        {proposal.automatic_repair_available ? (
          <span className="inline-flex items-center gap-1 rounded-full bg-emerald-100 px-2 py-0.5 text-xs font-medium text-emerald-800">
            <Bot className="h-3 w-3" /> Auto-Reparatur möglich
          </span>
        ) : (
          <span className="inline-flex items-center gap-1 rounded-full bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-600">
            <ListChecks className="h-3 w-3" /> Nur Anleitung
          </span>
        )}
      </div>
      <div className="mt-1 font-semibold text-slate-900">{proposal.title}</div>
      <p className="mt-1 text-sm text-slate-600">{proposal.description}</p>
      {chosenLabel && (
        <div className="mt-2 inline-flex items-center gap-1 text-xs font-medium text-emerald-700">
          <CheckCircle2 className="h-3.5 w-3.5" /> {chosenLabel}
        </div>
      )}
    </button>
  )
}

function TabButton({
  active,
  disabled,
  title,
  onClick,
  children,
}: {
  active: boolean
  disabled?: boolean
  title?: string
  onClick: () => void
  children: ReactNode
}) {
  return (
    <button
      onClick={onClick}
      disabled={disabled}
      title={title}
      className={`inline-flex items-center gap-1.5 rounded-t-md border-b-2 px-4 py-2 text-sm font-medium transition-colors disabled:cursor-not-allowed disabled:opacity-40 ${
        active ? 'border-indigo-600 text-indigo-700' : 'border-transparent text-slate-500 hover:text-slate-800'
      }`}
    >
      {children}
    </button>
  )
}

export default function ProposalSection({ incident, busyAction, onDecide }: Props) {
  const proposals = [...incident.proposals].sort((a, b) => a.position - b.position)
  const [selectedId, setSelectedId] = useState<string | null>(incident.selected_proposal_id)
  const [mode, setMode] = useState<Mode>(incident.repair_mode === 'AUTOMATIC' ? 'automatic' : 'manual')

  const selected = proposals.find((p) => p.id === selectedId) ?? null
  const activeMode: Mode = selected?.automatic_repair_available ? mode : 'manual'
  const canDecide = incident.status === 'PENDING' && busyAction === null

  const chosenLabel = (p: RepairProposal) => {
    if (p.id !== incident.selected_proposal_id) return null
    return incident.repair_mode === 'AUTOMATIC' ? 'Gewählt: automatisch repariert' : 'Gewählt: selbst behoben'
  }

  return (
    <>
      <DiagnosisBox incident={incident} />

      <section>
        <h2 className="font-semibold text-slate-800">Lösungsvorschläge ({proposals.length})</h2>
        <p className="text-sm text-slate-500">
          Wähle einen Vorschlag. Du kannst den Fehler selbst beheben oder, falls möglich, automatisch reparieren lassen.
        </p>
        <div className="mt-3 grid gap-3 lg:grid-cols-3">
          {proposals.map((p) => (
            <ProposalCard
              key={p.id}
              proposal={p}
              active={p.id === selectedId}
              chosenLabel={chosenLabel(p)}
              onSelect={() => setSelectedId(p.id)}
            />
          ))}
        </div>
      </section>

      {selected && (
        <section className="rounded-lg border border-slate-200 bg-white">
          <div className="flex gap-1 border-b border-slate-200 px-2">
            <TabButton active={activeMode === 'manual'} onClick={() => setMode('manual')}>
              <Wrench className="h-4 w-4" /> Selbst reparieren
            </TabButton>
            <TabButton
              active={activeMode === 'automatic'}
              disabled={!selected.automatic_repair_available}
              title={selected.automatic_repair_available ? undefined : 'Für diesen Vorschlag ist keine automatische Reparatur möglich'}
              onClick={() => setMode('automatic')}
            >
              <Bot className="h-4 w-4" /> Automatisch reparieren
            </TabButton>
          </div>

          {activeMode === 'manual' ? (
            <div className="p-4">
              <ol className="list-decimal space-y-2 pl-5 text-sm text-slate-700">
                {selected.steps.map((step, idx) => (
                  <li key={idx}>{step}</li>
                ))}
              </ol>
              <div className="mt-4 flex justify-end">
                <button
                  onClick={() => onDecide('resolve-manually', selected.id)}
                  disabled={!canDecide}
                  className="inline-flex items-center gap-1.5 rounded-md bg-indigo-600 px-4 py-2 text-sm font-medium text-white hover:bg-indigo-700 disabled:cursor-not-allowed disabled:opacity-50"
                >
                  {busyAction === 'resolve-manually' ? <Loader2 className="h-4 w-4 animate-spin" /> : <CheckCircle2 className="h-4 w-4" />}
                  Erledigt, selbst behoben
                </button>
              </div>
            </div>
          ) : (
            <div className="flex flex-col gap-3 p-4">
              <p className="text-sm text-slate-600">
                Die KI ändert diese Node(s):{' '}
                <span className="font-mono font-semibold">{selected.changed_node_names.join(', ')}</span>. Prüfe die Änderungen
                und gib die Reparatur frei.
              </p>
              <div className="flex h-[32rem] flex-col">
                <DiffView key={selected.id} original={incident.original_workflow_json} repaired={selected.repaired_workflow_json} />
              </div>
              <div className="flex justify-end">
                <button
                  onClick={() => onDecide('approve', selected.id)}
                  disabled={!canDecide}
                  className="inline-flex items-center gap-1.5 rounded-md bg-emerald-600 px-4 py-2 text-sm font-medium text-white hover:bg-emerald-700 disabled:cursor-not-allowed disabled:opacity-50"
                >
                  {busyAction === 'approve' ? <Loader2 className="h-4 w-4 animate-spin" /> : <CheckCircle2 className="h-4 w-4" />}
                  Reparatur freigeben
                </button>
              </div>
            </div>
          )}
        </section>
      )}
    </>
  )
}
