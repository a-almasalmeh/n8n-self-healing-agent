export type IncidentStatus = 'PENDING' | 'APPROVED' | 'RESOLVED_MANUALLY' | 'REJECTED' | 'FAILED'
export type CauseLocation = 'WORKFLOW' | 'EXTERNAL'
export type RepairMode = 'AUTOMATIC' | 'MANUAL'
export type DecisionAction = 'approve' | 'resolve-manually' | 'reject'

export interface RepairProposal {
  id: string
  title: string
  description: string
  steps: string[]
  automatic_repair_available: boolean
  repaired_workflow_json: unknown
  changed_node_names: string[]
  position: number
}

export interface HealingIncident {
  id: string
  timestamp: string
  workflow_id: string
  workflow_name: string
  failed_node: string
  error_message: string
  original_workflow_json: unknown
  diagnosis: string | null
  cause_location: CauseLocation | null
  proposals: RepairProposal[]
  selected_proposal_id: string | null
  repair_mode: RepairMode | null
  error: string | null
  status: IncidentStatus
}
