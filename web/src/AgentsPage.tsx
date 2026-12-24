import { useState } from 'react'
import { addAgent, answerAgent, changeAgent, pauseAgents, renewAgentToken, type Agent, type AgentConnection, type AgentRequest, type Agents } from './api'
import { CommitInput } from './CommitInput'
import { Copy } from './Copy'
import { useAction } from './live'

export const NO_AGENTS: Agents = { endpoint: '', status: '', allPaused: false, agents: [], tools: [], asked: [] }

/** What agents ask to be allowed, over whatever page is open: they wait for the answer, and are refused without one. */
export function AgentRequests({ asked }: { asked: AgentRequest[] }) {
  const [failure, act] = useAction()
  return (
    <>
      {asked.map(({ id, agent, tool, sends, about, detail }) => (
        <section key={id} className="asked" role="alertdialog" aria-label={`Request from ${agent}`}>
          <p>
            <strong>{agent}</strong> asks to use <code>{tool}</code>, which {sends ? 'sends a request to a server' : 'changes something in Open Suite'}. <span className="quiet">{about}</span>
          </p>
          {detail && <pre>{detail}</pre>}
          <button type="button" onClick={() => act(answerAgent(id, false))}>
            Deny
          </button>{' '}
          <button type="button" onClick={() => act(answerAgent(id, true))}>
            Allow
          </button>
        </section>
      ))}
      {failure && (
        <p className="note" role="alert">
          {failure}
        </p>
      )}
    </>
  )
}

export function AgentsPage({ agents: { endpoint, status, allPaused, agents, tools }, problem }: { agents: Agents; problem: string }) {
  const [failure, act] = useAction()
  const [chosen, setChosen] = useState<number | null>(null)
  const [connection, setConnection] = useState<AgentConnection | null>(null)
  const agent = agents.find((a) => a.id === chosen) ?? agents[0]

  const connect = (action: Promise<AgentConnection>) =>
    act(
      action.then((made) => {
        setChosen(made.id)
        setConnection(made)
      }),
    )

  return (
    <>
      <div className="bar">
        <button type="button" className="primary" onClick={() => connect(addAgent(''))}>
          Connect MCP agent
        </button>
        {agents.length > 0 && (
          <label>
            <input type="checkbox" checked={!allPaused} onChange={(e) => act(pauseAgents(!e.target.checked))} /> All agents
          </label>
        )}
        <span className="quiet">
          Server: {endpoint}, {status.toLowerCase()}
        </span>
      </div>
      {(failure || problem) && (
        <p className="note" role="alert">
          {failure || problem}
        </p>
      )}
      <main className="agents">
        <ul aria-label="Agents">
          {agents.map((a) => (
            <li key={a.id}>
              <input type="checkbox" aria-label={`Let ${a.name} run`} checked={!a.paused} onChange={(e) => act(changeAgent(a.id, e.target.checked ? 'resume' : 'pause'))} />
              <button type="button" aria-pressed={a === agent} onClick={() => setChosen(a.id)}>
                {a.name} <small className="quiet">{a.refused ? 'Paused' : a.calls.length === 1 ? '1 call' : `${a.calls.length} calls`}</small>
              </button>
            </li>
          ))}
        </ul>
        {agent ? (
          <Details key={agent.id} agent={agent} tools={tools} connection={connection?.id === agent.id ? connection : null} onAct={act} onRenew={() => connect(renewAgentToken(agent.id))} />
        ) : (
          <p className="empty">
            Let AI tools on this computer, such as Claude Code and Codex, work with Open Suite through MCP. Each one is an agent with its own token, a switch that pauses it, and a record of every call it makes.
          </p>
        )}
      </main>
    </>
  )
}

interface DetailsProps {
  agent: Agent
  tools: Agents['tools']
  connection: AgentConnection | null
  onAct: (action: Promise<unknown>) => void
  onRenew: () => void
}

function Details({ agent: { id, name, tools: allowed, calls }, tools, connection, onAct, onRenew }: DetailsProps) {
  const [removing, setRemoving] = useState(false)
  return (
    <div className="details">
      <div className="fields">
        <CommitInput className="name" label="Agent name" value={name} onCommit={(to) => onAct(changeAgent(id, 'rename', { name: to }))} />
        <button type="button" title="The present token stops working at once" onClick={onRenew}>
          New token
        </button>
        {removing ? (
          <>
            <button type="button" onClick={() => onAct(changeAgent(id, 'remove'))}>
              Delete {name}
            </button>
            <button type="button" onClick={() => setRemoving(false)}>
              Keep it
            </button>
          </>
        ) : (
          <button type="button" onClick={() => setRemoving(true)}>
            Delete agent
          </button>
        )}
      </div>
      {connection && <Connection {...connection} />}
      <h2>Tools</h2>
      <ul className="allowed" aria-label="Tools it may use">
        {tools.map((t) => (
          <li key={t.name}>
            <label title={t.about}>
              <input type="checkbox" checked={allowed.includes(t.name)} onChange={(e) => onAct(changeAgent(id, 'tool', { tool: t.name, allowed: e.target.checked ? '1' : '0' }))} /> <code>{t.name}</code>
              {t.asks && <span className="quiet"> changes something, asks first</span>}
            </label>
          </li>
        ))}
      </ul>
      <h2>Activity</h2>
      {calls.length === 0 ? (
        <p className="quiet">No calls yet.</p>
      ) : (
        <table className="history">
          <thead>
            <tr>
              <th className="size">Time</th>
              <th>Tool</th>
              <th>Result</th>
            </tr>
          </thead>
          <tbody>
            {calls.map((c, i) => (
              <tr key={calls.length - i}>
                <td className="size">{new Date(c.time).toLocaleTimeString()}</td>
                <td>{c.tool}</td>
                <td title={c.outcome}>{c.outcome}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
  )
}

function Connection({ endpoint, token }: AgentConnection) {
  const configuration = JSON.stringify({ mcpServers: { 'open-suite': { type: 'http', url: endpoint, headers: { Authorization: `Bearer ${token}` } } } }, null, 2)
  return (
    <section aria-label="How to connect it">
      <p className="note">The token is shown only now: if it is lost, make a new one. Most MCP clients read a configuration like this.</p>
      <pre className="configuration">{configuration}</pre>
      <Copy text={configuration} label="Copy configuration" /> <Copy text={token} label="Copy token" />
    </section>
  )
}
