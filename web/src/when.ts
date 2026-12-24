const day = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', year: 'numeric' })
const time = new Intl.DateTimeFormat('en-GB', { hour: '2-digit', minute: '2-digit', second: '2-digit' })

/** A moment as the desktop writes it, such as 18:47:02 24 Dec 2026; nothing for 0, which is never. */
export const when = (millis: number): string => (millis === 0 ? '' : `${time.format(millis)} ${day.format(millis)}`)
