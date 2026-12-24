import { useSyncExternalStore } from 'react'
import type { AttackOptions, GrepMatch, ResourcePool } from './api'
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
  /** The characters URL-encoded in each finished payload; empty for none. */
  encode: string
}

export interface Draft {
  id: number
  target: string
  updateHost: boolean
  request: Editable
  type: AttackType
  sets: PayloadSet[]
  pool: ResourcePool
  options: AttackOptions
  grep: GrepMatch
}

/** The characters Burp URL-encodes by default, so a payload travels unchanged in the request. */
export const DEFAULT_ENCODE = '.\\=<>?+&*;:"{}|^`#'

export const NEW_SET: PayloadSet = { kind: 'list', list: '', from: '1', to: '100', step: '1', hex: false, encode: DEFAULT_ENCODE }

export const DEFAULT_POOL: ResourcePool = { concurrent: 10, delayMs: 0 }
export const DEFAULT_OPTIONS: AttackOptions = { baseline: false, storeResponses: true, retries: 0, redirects: 'never' }
export const DEFAULT_GREP: GrepMatch = {
  enabled: false,
  items: ['error', 'exception', 'illegal', 'invalid', 'fail', 'stack', 'access', 'directory', 'file', 'not found', 'unknown', 'SQL', 'ODBC', 'syntax', 'ORA-'].join('\n'),
  regex: false,
  caseSensitive: false,
  excludeHeaders: true,
}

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
  change([...drafts, { id, target, updateHost: true, request: toEditable(bytes), type: 'SNIPER', sets: [NEW_SET], pool: DEFAULT_POOL, options: DEFAULT_OPTIONS, grep: DEFAULT_GREP }])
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
