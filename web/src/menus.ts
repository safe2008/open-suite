import type { Item, Menu } from './MenuBar'
import type { Theme } from './theme'
import { TOOLS, type Place } from './tools'

const PROJECT = 'https://github.com/open-web-security/open-suite'
const DOCS = 'https://open-web-security.github.io/open-suite/docs/'

/** Items that are in the desktop's menus and not in the Web App yet. */
const later = (...labels: string[]): Item[] => labels.map((label) => ({ label }))

/** The desktop's menus, without what only a desktop application can do. */
export function menus(go: (to: Partial<Place>) => void, theme: Theme, setTheme: (theme: Theme) => void): Menu[] {
  return [
    {
      label: 'Open Suite',
      groups: [
        later('Search'),
        [{ label: 'Settings', run: () => go({ tool: 'Settings' }) }, ...later('Configuration library')],
        [...later('Clickjacking proof of concept'), { label: 'Collaborator client', run: () => go({ tool: 'Collaborator' }) }],
        later('Save state', 'Restore state'),
        later('Exit'),
      ],
    },
    { label: 'Project', groups: [later('Rename', 'Save copy', 'Import project file'), later('Project size')] },
    { label: 'Intruder', groups: [later('Start attack', 'Open saved attack')] },
    {
      label: 'Repeater',
      groups: [
        later('Send all tabs in sequence (separate connections)', 'Send all tabs in parallel'),
        later('Reopen closed tab'),
      ],
    },
    {
      label: 'View',
      groups: [
        [...TOOLS].sort().map((tool) => ({ label: tool, run: () => go({ tool }) })),
        [
          { label: 'Dark theme', checked: theme === 'dark', run: () => setTheme('dark') },
          { label: 'Light theme', checked: theme === 'light', run: () => setTheme('light') },
        ],
      ],
    },
    {
      label: 'Help',
      groups: [
        [
          { label: 'Open Suite documentation', href: DOCS },
          { label: 'Using Open Suite', run: () => go({ tool: 'Discover' }) },
        ],
        [
          { label: 'Support Center', href: `${PROJECT}/issues` },
          { label: 'Release notes', href: `${PROJECT}/releases` },
          { label: 'Report bug', href: `${PROJECT}/issues/new` },
          ...later('Diagnostics', "Health check for Open Suite's browser"),
        ],
        [...later('About'), { label: 'Check for updates', href: `${PROJECT}/releases/latest` }],
      ],
    },
  ]
}
