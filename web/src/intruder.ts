import { useSyncExternalStore } from 'react'
import { toEditable, type Editable } from './edit'

export const ATTACK_TYPES = {
  SNIPER: ['Sniper', 'One payload set. Each position in turn takes every payload, and the others keep their own value.'],
  BATTERING_RAM: ['Battering ram', 'One payload set. Every position takes the same payload at once.'],
  PITCHFORK: ['Pitchfork', 'A payload set for each position, taken side by side: the first of each, then the second of each.'],
  CLUSTER_BOMB: ['Cluster bomb', 'A payload set for each position, in every combination.'],
} as const
export type AttackType = keyof typeof ATTACK_TYPES

export interface PayloadSet {
  kind: 'list' | 'numbers'
  /** One payload to a line. */
  list: string
  from: string
  to: string
  step: string
  hex: boolean
}

export interface Draft {
  id: number
  target: string
  request: Editable
  type: AttackType
  sets: PayloadSet[]
}

export const NEW_SET: PayloadSet = { kind: 'list', list: '', from: '1', to: '100', step: '1', hex: false }

/** Sniper and Battering ram use one set for all positions. */
export const setsNeeded = (type: AttackType, positions: number): number =>
  type === 'PITCHFORK' || type === 'CLUSTER_BOMB' ? Math.max(1, positions) : 1

// Here and not in a page, since any page can send to Intruder. Gone on a reload.
let drafts: readonly Draft[] = []
let lastId = 0
const listeners = new Set<() => void>()

function change(to: readonly Draft[]) {
  drafts = to
  for (const listener of listeners) listener()
}

/** Gives the id of the new tab. */
export function sendToIntruder(target: string, bytes: Uint8Array): number {
  const id = ++lastId
  change([...drafts, { id, target, request: toEditable(bytes), type: 'SNIPER', sets: [NEW_SET] }])
  return id
}

export const closeDraft = (id: number): void => change(drafts.filter((d) => d.id !== id))
export const changeDraft = (id: number, to: Partial<Draft>): void => change(drafts.map((d) => (d.id === id ? { ...d, ...to } : d)))

export function useDrafts(): readonly Draft[] {
  return useSyncExternalStore(
    (listener) => {
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    () => drafts,
  )
}
