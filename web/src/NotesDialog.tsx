import { useEffect, useRef, useState } from 'react'

interface Props {
  count: number
  start: string
  onSave: (notes: string) => void
  onClose: () => void
}

export function NotesDialog({ count, start, onSave, onClose }: Props) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [notes, setNotes] = useState(start)
  useEffect(() => {
    dialog.current?.showModal()
  }, [])
  return (
    <dialog ref={dialog} aria-label="Notes" onClose={onClose}>
      <form
        onSubmit={(e) => {
          e.preventDefault()
          onSave(notes)
          dialog.current?.close()
        }}
      >
        <h2>Notes</h2>
        <label className="field">
          {count === 1 ? 'Notes on this item' : `Notes on ${count.toLocaleString()} items, in place of any they have`}
          <textarea rows={5} autoFocus value={notes} onChange={(e) => setNotes(e.target.value)} />
        </label>
        <div className="actions">
          <button type="button" onClick={() => dialog.current?.close()}>
            Cancel
          </button>
          <button type="submit" className="primary">
            Save
          </button>
        </div>
      </form>
    </dialog>
  )
}
