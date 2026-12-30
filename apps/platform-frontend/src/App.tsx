import {
  useEffect,
  useMemo,
  useState,
  type FormEvent,
} from 'react'

import {
  connectAws,
  createApplication,
  createDeployment,
  destroyAwsRuntime,
  disconnectAws,
  getApplications,
  getAwsStatus,
  getDeploymentEvents,
  getDeployments,
  provisionAwsRuntime,
  rollbackDeployment,
} from './api/cloudforge'

import type {
  AwsConnectionStatus,
  CloudApplication,
  Deployment,
  DeploymentEnvironment,
  DeploymentEvent,
} from './api/types'

import './App.css'

const ENVIRONMENT_LABELS: Record<DeploymentEnvironment, string> = {
  DEVELOPMENT: 'Development',
  STAGING: 'Staging',
  PRODUCTION: 'Production',
}

function App() {
  const [applications, setApplications] = useState<CloudApplication[]>([])
  const [selectedApplication, setSelectedApplication] = useState<CloudApplication | null>(null)
  const [deployments, setDeployments] = useState<Deployment[]>([])
  const [selectedDeploymentId, setSelectedDeploymentId] = useState<string | null>(null)
  const [deploymentEvents, setDeploymentEvents] = useState<DeploymentEvent[]>([])

  const [name, setName] = useState('')
  const [repositoryUrl, setRepositoryUrl] = useState('')
  const [defaultBranch, setDefaultBranch] = useState('main')
  const [imageTag, setImageTag] = useState('')
  const [environment, setEnvironment] = useState<DeploymentEnvironment>('DEVELOPMENT')
  const [historyFilter, setHistoryFilter] = useState<'ALL' | DeploymentEnvironment>('ALL')

  const [isLoadingApps, setIsLoadingApps] = useState(true)
  const [isLoadingDeployments, setIsLoadingDeployments] = useState(false)
  const [isLoadingEvents, setIsLoadingEvents] = useState(false)
  const [isCreatingApp, setIsCreatingApp] = useState(false)
  const [isDeploying, setIsDeploying] = useState(false)
  const [rollingBackId, setRollingBackId] = useState<string | null>(null)

  const [error, setError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const [awsStatus, setAwsStatus] = useState<AwsConnectionStatus | null>(null)
  const [isAwsModalOpen, setIsAwsModalOpen] = useState(false)
  const [awsRegion, setAwsRegion] = useState('eu-central-1')
  const [awsAccessKeyId, setAwsAccessKeyId] = useState('')
  const [awsSecretAccessKey, setAwsSecretAccessKey] = useState('')
  const [isConnectingAws, setIsConnectingAws] = useState(false)
  const [isProvisioningAws, setIsProvisioningAws] = useState(false)
  const [awsModalError, setAwsModalError] = useState<string | null>(null)

  const selectedDeployment =
    deployments.find((deployment) => deployment.id === selectedDeploymentId) ?? null

  const filteredDeployments = useMemo(() => {
    if (historyFilter === 'ALL') {
      return deployments
    }
    return deployments.filter((d) => d.environment === historyFilter)
  }, [deployments, historyFilter])

  const deploymentStats = useMemo(() => {
    const succeeded = deployments.filter((d) => d.status === 'SUCCEEDED').length
    const active = deployments.filter((d) => d.status === 'QUEUED' || d.status === 'RUNNING').length

    return {
      total: deployments.length,
      succeeded,
      active,
    }
  }, [deployments])

  async function loadApplications(selectFirstIfEmpty = false) {
    try {
      const result = await getApplications()
      setApplications(result)
      setError(null)

      if (selectFirstIfEmpty && result.length > 0) {
        setSelectedApplication((prev) => prev ?? result[0])
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Applications could not be loaded.')
    } finally {
      setIsLoadingApps(false)
    }
  }

  async function loadDeployments(application: CloudApplication, silent = false) {
    try {
      if (!silent) {
        setIsLoadingDeployments(true)
      }
      const result = await getDeployments(application.id)
      setDeployments(result)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Deployments could not be loaded.')
    } finally {
      if (!silent) {
        setIsLoadingDeployments(false)
      }
    }
  }

  async function loadDeploymentEvents(deploymentId: string, silent = false) {
    try {
      if (!silent) {
        setIsLoadingEvents(true)
      }
      const result = await getDeploymentEvents(deploymentId)
      setDeploymentEvents(result)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Deployment timeline could not be loaded.')
    } finally {
      if (!silent) {
        setIsLoadingEvents(false)
      }
    }
  }

  useEffect(() => {
    let active = true

    getApplications()
      .then((result) => {
        if (!active) return
        setApplications(result)
        setError(null)
        if (result.length > 0) {
          setSelectedApplication((prev) => prev ?? result[0])
        }
      })
      .catch((err: unknown) => {
        if (!active) return
        setError(err instanceof Error ? err.message : 'Applications could not be loaded.')
      })
      .finally(() => {
        if (active) {
          setIsLoadingApps(false)
        }
      })

    getAwsStatus()
      .then((status) => {
        if (active) {
          setAwsStatus(status)
        }
      })
      .catch(() => {
        // Non-blocking: AWS connection starts disconnected if unavailable
      })

    return () => {
      active = false
    }
  }, [])

  useEffect(() => {
    if (!selectedApplication) {
      return
    }

    let active = true

    getDeployments(selectedApplication.id)
      .then((result) => {
        if (!active) return
        setDeployments(result)
      })
      .catch((err: unknown) => {
        if (!active) return
        setError(err instanceof Error ? err.message : 'Deployments could not be loaded.')
      })

    return () => {
      active = false
    }
  }, [selectedApplication])

  useEffect(() => {
    if (!selectedDeploymentId) {
      return
    }

    let active = true

    getDeploymentEvents(selectedDeploymentId)
      .then((result) => {
        if (!active) return
        setDeploymentEvents(result)
      })
      .catch((err: unknown) => {
        if (!active) return
        setError(err instanceof Error ? err.message : 'Deployment timeline could not be loaded.')
      })

    return () => {
      active = false
    }
  }, [selectedDeploymentId])

  const hasActiveDeployment = deployments.some(
    (deployment) => deployment.status === 'QUEUED' || deployment.status === 'RUNNING',
  )

  useEffect(() => {
    if (!selectedApplication || !hasActiveDeployment) {
      return
    }

    const interval = window.setInterval(() => {
      void loadDeployments(selectedApplication, true)

      if (selectedDeploymentId) {
        void loadDeploymentEvents(selectedDeploymentId, true)
      }
    }, 3000)

    return () => {
      window.clearInterval(interval)
    }
  }, [selectedApplication, selectedDeploymentId, hasActiveDeployment])

  async function handleCreateApplication(event: FormEvent) {
    event.preventDefault()

    const trimmedName = name.trim()
    const trimmedRepo = repositoryUrl.trim()
    const trimmedBranch = defaultBranch.trim() || 'main'

    if (!trimmedName || !trimmedRepo) {
      setError('Application name and GitHub repository URL are required.')
      return
    }

    try {
      setIsCreatingApp(true)
      setError(null)
      setNotice(null)

      const created = await createApplication({
        name: trimmedName,
        repositoryUrl: trimmedRepo,
        defaultBranch: trimmedBranch,
      })

      setName('')
      setRepositoryUrl('')
      setDefaultBranch('main')
      await loadApplications()
      setDeployments([])
      setSelectedDeploymentId(null)
      setDeploymentEvents([])
      setSelectedApplication(created)
      setNotice(`Application "${created.name}" registered.`)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Application creation failed.')
    } finally {
      setIsCreatingApp(false)
    }
  }

  async function handleDeploy(event: FormEvent) {
    event.preventDefault()

    if (!selectedApplication) {
      setError('Please select an application first.')
      return
    }

    const trimmedTag = imageTag.trim()
    if (!trimmedTag) {
      setError('Please enter an immutable image tag or Git SHA.')
      return
    }

    try {
      setIsDeploying(true)
      setError(null)
      setNotice(null)

      const createdDeployment = await createDeployment(selectedApplication.id, {
        environment,
        imageTag: trimmedTag,
      })

      setImageTag('')
      setSelectedDeploymentId(createdDeployment.id)
      setNotice(`Deployment started · ID: ${createdDeployment.id}`)

      await new Promise((resolve) => window.setTimeout(resolve, 400))
      await loadDeployments(selectedApplication, true)
      await loadDeploymentEvents(createdDeployment.id, true)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Deployment creation failed.')
    } finally {
      setIsDeploying(false)
    }
  }

  async function handleRollback(deploymentId: string) {
    if (!selectedApplication) {
      return
    }

    try {
      setRollingBackId(deploymentId)
      setError(null)
      setNotice(null)

      const rollback = await rollbackDeployment(deploymentId)
      setSelectedDeploymentId(rollback.id)
      setNotice(`Rollback started · ID: ${rollback.id}`)

      await new Promise((resolve) => window.setTimeout(resolve, 400))
      await loadDeployments(selectedApplication, true)
      await loadDeploymentEvents(rollback.id, true)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Rollback failed.')
    } finally {
      setRollingBackId(null)
    }
  }

  async function handleConnectAws(event: FormEvent) {
    event.preventDefault()

    try {
      setIsConnectingAws(true)
      setAwsModalError(null)

      const status = await connectAws({
        region: awsRegion,
        accessKeyId: awsAccessKeyId,
        secretAccessKey: awsSecretAccessKey,
      })

      setAwsStatus(status)
      setAwsAccessKeyId('')
      setAwsSecretAccessKey('')
      setIsAwsModalOpen(false)
      setNotice(`AWS connected · Account ${status.accountId} (${status.region})`)
    } catch (err) {
      setAwsModalError(err instanceof Error ? err.message : 'AWS connection failed.')
    } finally {
      setIsConnectingAws(false)
    }
  }

  async function handleDisconnectAws() {
    try {
      setIsConnectingAws(true)
      setAwsModalError(null)
      const status = await disconnectAws()
      setAwsStatus(status)
      setIsAwsModalOpen(false)
      setNotice('AWS account disconnected.')
    } catch (err) {
      setAwsModalError(err instanceof Error ? err.message : 'Disconnect failed.')
    } finally {
      setIsConnectingAws(false)
    }
  }

  async function handleProvisionAws() {
    try {
      setIsProvisioningAws(true)
      setAwsModalError(null)
      const status = await provisionAwsRuntime()
      setAwsStatus(status)
      setNotice(`AWS Runtime ready · http://${status.albDnsName}`)
    } catch (err) {
      setAwsModalError(err instanceof Error ? err.message : 'AWS provisioning failed.')
    } finally {
      setIsProvisioningAws(false)
    }
  }

  async function handleDestroyAwsRuntime() {
    try {
      setIsProvisioningAws(true)
      setAwsModalError(null)
      const status = await destroyAwsRuntime()
      setAwsStatus(status)
      setNotice('AWS Runtime resources destroyed.')
    } catch (err) {
      setAwsModalError(err instanceof Error ? err.message : 'AWS runtime cleanup failed.')
    } finally {
      setIsProvisioningAws(false)
    }
  }

  function statusClass(status: Deployment['status']) {
    return `badge badge-${status.toLowerCase()}`
  }

  function shortSha(value: string) {
    if (value.length <= 14) {
      return value
    }

    return `${value.slice(0, 8)}…${value.slice(-6)}`
  }

  function formatDate(value: string) {
    return new Date(value).toLocaleString(undefined, {
      day: '2-digit',
      month: 'short',
      year: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    })
  }

  return (
    <div className="shell">
      <header className="topbar">
        <div className="brand">
          <div className="brand-dot" aria-hidden="true" />
          <div>
            <h1>CloudForge</h1>
            <p>Self-Service Delivery Control Plane</p>
          </div>
        </div>

        <div className="summary-strip" aria-label="Platform summary">
          <div className="summary-item">
            <span>Applications</span>
            <strong>{applications.length}</strong>
          </div>
          <div className="summary-item">
            <span>Deployments</span>
            <strong>{deploymentStats.total}</strong>
          </div>
          <div className="summary-item">
            <span>Succeeded</span>
            <strong className="text-success">{deploymentStats.succeeded}</strong>
          </div>
          <div className="summary-item">
            <span>Active</span>
            <strong className="text-running">{deploymentStats.active}</strong>
          </div>
          <div className="env-pill">
            <span className="live-dot" />
            <span>{ENVIRONMENT_LABELS[environment]}</span>
          </div>
          <button
            type="button"
            className={`aws-pill ${awsStatus?.connected ? 'aws-pill-connected' : ''}`}
            onClick={() => {
              setAwsModalError(null)
              setIsAwsModalOpen(true)
            }}
          >
            <span className={`aws-dot ${awsStatus?.connected ? 'aws-dot-on' : ''}`} />
            <span>
              {awsStatus?.connected
                ? awsStatus.provisioned
                  ? `AWS Live: ${awsStatus.accountId}`
                  : `AWS: ${awsStatus.accountId}`
                : 'Connect AWS'}
            </span>
          </button>
        </div>
      </header>

      <main className="container">
        {error && (
          <div className="banner banner-error" role="alert">
            <span>{error}</span>
            <button type="button" className="banner-close" onClick={() => setError(null)}>
              Dismiss
            </button>
          </div>
        )}

        {notice && (
          <div className="banner banner-success" role="status">
            <span>{notice}</span>
            <button type="button" className="banner-close" onClick={() => setNotice(null)}>
              Dismiss
            </button>
          </div>
        )}

        <section className="top-grid">
          <article className="card">
            <div className="card-header">
              <div>
                <span className="eyebrow">Application Registry</span>
                <h2>Applications</h2>
              </div>
              <span className="pill-count">{applications.length}</span>
            </div>

            <form className="app-form" onSubmit={handleCreateApplication}>
              <input
                aria-label="Application name"
                placeholder="Application name (e.g. demo-app)"
                value={name}
                onChange={(event) => setName(event.target.value)}
                disabled={isCreatingApp}
                required
              />
              <input
                aria-label="GitHub repository URL"
                placeholder="https://github.com/org/repo"
                value={repositoryUrl}
                onChange={(event) => setRepositoryUrl(event.target.value)}
                disabled={isCreatingApp}
                required
              />
              <div className="form-inline-row">
                <input
                  aria-label="Default branch"
                  placeholder="Branch (main)"
                  value={defaultBranch}
                  onChange={(event) => setDefaultBranch(event.target.value)}
                  disabled={isCreatingApp}
                />
                <button className="btn-primary" type="submit" disabled={isCreatingApp}>
                  {isCreatingApp ? 'Adding...' : '+ Add Application'}
                </button>
              </div>
            </form>

            {isLoadingApps ? (
              <p className="empty-state">Loading applications...</p>
            ) : applications.length === 0 ? (
              <p className="empty-state">No applications registered yet.</p>
            ) : (
              <ul className="app-list">
                {applications.map((app) => {
                  const isSelected = selectedApplication?.id === app.id
                  return (
                    <li key={app.id}>
                      <button
                        type="button"
                        className={`app-item ${isSelected ? 'app-item-active' : ''}`}
                        onClick={() => {
                          setSelectedDeploymentId(null)
                          setDeploymentEvents([])
                          setSelectedApplication(app)
                        }}
                      >
                        <div className="app-item-main">
                          <strong>{app.name}</strong>
                          <span className="app-url" title={app.repositoryUrl}>
                            {app.repositoryUrl}
                          </span>
                        </div>
                        <span className="branch-tag">{app.defaultBranch}</span>
                      </button>
                    </li>
                  )
                })}
              </ul>
            )}
          </article>

          <article className="card">
            <div className="card-header">
              <div>
                <span className="eyebrow">New Delivery</span>
                <h2>Deploy Release</h2>
              </div>
              {selectedApplication && (
                <span className="selected-chip">{selectedApplication.name}</span>
              )}
            </div>

            {!selectedApplication ? (
              <p className="empty-state">Select an application from the left to start a deployment.</p>
            ) : (
              <form className="deploy-form" onSubmit={handleDeploy}>
                <div className="selected-app-meta">
                  <div>
                    <small>Repository</small>
                    <p title={selectedApplication.repositoryUrl}>{selectedApplication.repositoryUrl}</p>
                  </div>
                  <div>
                    <small>Branch</small>
                    <p>{selectedApplication.defaultBranch}</p>
                  </div>
                </div>

                <div className="deploy-fields">
                  <label className="field">
                    <span>Environment</span>
                    <select
                      value={environment}
                      onChange={(event) => setEnvironment(event.target.value as DeploymentEnvironment)}
                      disabled={isDeploying}
                    >
                      <option value="DEVELOPMENT">Development</option>
                      <option value="STAGING">Staging</option>
                      <option value="PRODUCTION">Production</option>
                    </select>
                  </label>

                  <label className="field">
                    <span>Immutable Image Tag / Git SHA</span>
                    <input
                      placeholder="e.g. a1b2c3d4... or v1.0.0"
                      value={imageTag}
                      onChange={(event) => setImageTag(event.target.value)}
                      disabled={isDeploying}
                      required
                    />
                  </label>
                </div>

                <p className="helper-text">
                  {awsStatus?.provisioned
                    ? 'AWS Runtime active: CloudForge will build from GitHub, push to ECR, and deploy to ECS Fargate.'
                    : 'CloudForge records the request in PostgreSQL, triggers Jenkins with this immutable tag, and tracks status updates via secure callback.'}
                </p>

                <button className="btn-primary btn-block" type="submit" disabled={isDeploying}>
                  {isDeploying ? 'Starting Deployment...' : 'Start Deployment'}
                </button>
              </form>
            )}
          </article>
        </section>

        <section className="bottom-grid">
          <article className="card">
            <div className="card-header">
              <div>
                <span className="eyebrow">History</span>
                <h2>Deployment History</h2>
              </div>
              <div className="header-right">
                {hasActiveDeployment && <span className="live-badge">Live polling</span>}
                <select
                  aria-label="Filter deployments by environment"
                  className="filter-select"
                  value={historyFilter}
                  onChange={(event) =>
                    setHistoryFilter(event.target.value as 'ALL' | DeploymentEnvironment)
                  }
                >
                  <option value="ALL">All Envs</option>
                  <option value="DEVELOPMENT">Development</option>
                  <option value="STAGING">Staging</option>
                  <option value="PRODUCTION">Production</option>
                </select>
                <span className="pill-count">{filteredDeployments.length}</span>
              </div>
            </div>

            {!selectedApplication ? (
              <p className="empty-state">Select an application to view its deployment history.</p>
            ) : isLoadingDeployments ? (
              <p className="empty-state">Loading deployments...</p>
            ) : filteredDeployments.length === 0 ? (
              <p className="empty-state">No deployments found for this filter.</p>
            ) : (
              <div className="table-wrap">
                <table className="history-table">
                  <thead>
                    <tr>
                      <th>Environment / Image</th>
                      <th>Requested</th>
                      <th>Status</th>
                      <th className="align-right">Action</th>
                    </tr>
                  </thead>
                  <tbody>
                    {filteredDeployments.map((deployment) => {
                      const isRowSelected = selectedDeploymentId === deployment.id
                      const canRollback =
                        deployment.status === 'SUCCEEDED' && rollingBackId === null
                      const isRollingBackThis = rollingBackId === deployment.id

                      return (
                        <tr
                          key={deployment.id}
                          className={isRowSelected ? 'row-active' : ''}
                          onClick={() => setSelectedDeploymentId(deployment.id)}
                        >
                          <td>
                            <div className="env-row">
                              <span className="env-tag">{deployment.environment}</span>
                              {deployment.rollbackOfDeploymentId && (
                                <span className="rollback-tag">Rollback</span>
                              )}
                            </div>
                            <code className="sha-code" title={deployment.imageTag}>
                              {shortSha(deployment.imageTag)}
                            </code>
                          </td>
                          <td className="date-cell">{formatDate(deployment.requestedAt)}</td>
                          <td>
                            <span className={statusClass(deployment.status)}>
                              {deployment.status}
                            </span>
                          </td>
                          <td className="align-right">
                            <button
                              type="button"
                              className="btn-secondary"
                              disabled={!canRollback}
                              title={
                                deployment.status === 'SUCCEEDED'
                                  ? 'Roll back to this release'
                                  : 'Rollback is only available for SUCCEEDED deployments'
                              }
                              onClick={(event) => {
                                event.stopPropagation()
                                void handleRollback(deployment.id)
                              }}
                            >
                              {isRollingBackThis ? 'Rolling back...' : 'Rollback'}
                            </button>
                          </td>
                        </tr>
                      )
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </article>

          <article className="card">
            <div className="card-header">
              <div>
                <span className="eyebrow">Execution Timeline</span>
                <h2>Deployment Events</h2>
              </div>
              {selectedDeployment && (
                <span className={statusClass(selectedDeployment.status)}>
                  {selectedDeployment.status}
                </span>
              )}
            </div>

            {!selectedDeployment ? (
              <p className="empty-state">
                Click any row in Deployment History to inspect its step-by-step execution timeline.
              </p>
            ) : isLoadingEvents ? (
              <p className="empty-state">Loading timeline events...</p>
            ) : (
              <div className="timeline-body">
                <div className="timeline-meta">
                  <div>
                    <small>Deployment ID</small>
                    <code title={selectedDeployment.id}>{shortSha(selectedDeployment.id)}</code>
                  </div>
                  <div>
                    <small>Image Tag</small>
                    <code title={selectedDeployment.imageTag}>
                      {shortSha(selectedDeployment.imageTag)}
                    </code>
                  </div>
                </div>

                {selectedDeployment.failureReason && (
                  <div className="failure-box" role="status">
                    <small>Failure Reason</small>
                    <p>{selectedDeployment.failureReason}</p>
                  </div>
                )}

                {deploymentEvents.length === 0 ? (
                  <p className="empty-state">No timeline events recorded yet.</p>
                ) : (
                  <ol className="timeline-list">
                    {deploymentEvents.map((eventItem, index) => (
                      <li key={eventItem.id} className="timeline-item">
                        <span className="timeline-step">{index + 1}</span>
                        <div className="timeline-content">
                          <div className="timeline-top">
                            <strong>{eventItem.eventType}</strong>
                            <span>{formatDate(eventItem.createdAt)}</span>
                          </div>
                          {eventItem.message && <p>{eventItem.message}</p>}
                        </div>
                      </li>
                    ))}
                  </ol>
                )}
              </div>
            )}
          </article>
        </section>
      </main>

      {isAwsModalOpen && (
        <div
          className="modal-backdrop"
          role="dialog"
          aria-modal="true"
          aria-labelledby="aws-modal-title"
          onClick={() => setIsAwsModalOpen(false)}
        >
          <div className="modal-card" onClick={(event) => event.stopPropagation()}>
            <div className="card-header">
              <div>
                <span className="eyebrow">AWS Account Setup</span>
                <h2 id="aws-modal-title">Connect AWS Account</h2>
              </div>
              <button
                type="button"
                className="banner-close"
                onClick={() => setIsAwsModalOpen(false)}
              >
                Close
              </button>
            </div>

            {awsStatus?.connected && (
              <div className="aws-connected-box">
                <div>
                  <small>Connected Account</small>
                  <strong>{awsStatus.accountId}</strong>
                </div>
                <div>
                  <small>Region</small>
                  <strong>{awsStatus.region}</strong>
                </div>
                <div className="aws-arn-row">
                  <small>Verified IAM Identity</small>
                  <code>{awsStatus.callerArn}</code>
                </div>
                <div className="aws-arn-row">
                  <small>Access Key</small>
                  <code>{awsStatus.maskedAccessKeyId}</code>
                </div>
                <div className="aws-arn-row aws-runtime-actions">
                  {awsStatus.provisioned ? (
                    <>
                      <div>
                        <small>Live AWS ALB URL</small>
                        <a
                          href={`http://${awsStatus.albDnsName}`}
                          target="_blank"
                          rel="noreferrer"
                          className="alb-link"
                        >
                          {`http://${awsStatus.albDnsName}`}
                        </a>
                      </div>
                      <button
                        type="button"
                        className="btn-secondary"
                        disabled={isProvisioningAws || isConnectingAws}
                        onClick={() => void handleDestroyAwsRuntime()}
                      >
                        {isProvisioningAws ? 'Destroying...' : 'Destroy Runtime'}
                      </button>
                    </>
                  ) : (
                    <button
                      type="button"
                      className="btn-primary btn-block"
                      disabled={isProvisioningAws || isConnectingAws}
                      onClick={() => void handleProvisionAws()}
                    >
                      {isProvisioningAws
                        ? 'Provisioning ECR + ALB + ECS...'
                        : 'Provision AWS Runtime (ECR + ALB + ECS)'}
                    </button>
                  )}
                </div>
              </div>
            )}

            {awsModalError && (
              <div className="banner banner-error" role="alert" style={{ marginBottom: 12 }}>
                <span>{awsModalError}</span>
              </div>
            )}

            <form className="app-form" onSubmit={handleConnectAws}>
              <label className="field">
                <span>AWS Region</span>
                <select
                  value={awsRegion}
                  onChange={(event) => setAwsRegion(event.target.value)}
                  disabled={isConnectingAws}
                >
                  <option value="eu-central-1">eu-central-1 (Frankfurt)</option>
                  <option value="eu-west-1">eu-west-1 (Ireland)</option>
                  <option value="us-east-1">us-east-1 (N. Virginia)</option>
                  <option value="us-west-2">us-west-2 (Oregon)</option>
                </select>
              </label>

              <label className="field">
                <span>IAM Access Key ID</span>
                <input
                  placeholder="AKIA..."
                  value={awsAccessKeyId}
                  onChange={(event) => setAwsAccessKeyId(event.target.value)}
                  disabled={isConnectingAws}
                  required
                />
              </label>

              <label className="field">
                <span>IAM Secret Access Key</span>
                <input
                  type="password"
                  placeholder="••••••••••••••••"
                  value={awsSecretAccessKey}
                  onChange={(event) => setAwsSecretAccessKey(event.target.value)}
                  disabled={isConnectingAws}
                  required
                />
              </label>

              <div className="modal-actions">
                <button className="btn-primary" type="submit" disabled={isConnectingAws}>
                  {isConnectingAws ? 'Verifying with AWS...' : 'Connect & Verify'}
                </button>
                {awsStatus?.connected && (
                  <button
                    type="button"
                    className="btn-secondary"
                    disabled={isConnectingAws}
                    onClick={() => void handleDisconnectAws()}
                  >
                    Disconnect
                  </button>
                )}
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  )
}

export default App
