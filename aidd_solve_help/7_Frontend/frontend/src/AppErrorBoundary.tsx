import { Component, type ErrorInfo, type ReactNode } from 'react'
import i18n from './i18n'
import { captureException } from './lib/observability'
import { isStaffHost } from './lib/staffHost'

type Props = { children: ReactNode }
type State = { error: Error | null }

export class AppErrorBoundary extends Component<Props, State> {
  state: State = { error: null }

  static getDerivedStateFromError(error: Error): State {
    return { error }
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    captureException(error, { componentStack: info.componentStack ?? '' })
  }

  render() {
    if (this.state.error) {
      const msg = this.state.error.message || String(this.state.error)
      return (
        <div
          style={{
            minHeight: '100dvh',
            padding: 24,
            maxWidth: 560,
            margin: '0 auto',
            fontFamily: 'system-ui, sans-serif',
            background: '#0c0e17',
            color: '#e9ecef',
            display: 'flex',
            flexDirection: 'column',
            gap: 16,
            justifyContent: 'center',
          }}
        >
          <h1 style={{ fontSize: 20, fontWeight: 800, margin: 0 }}>{i18n.t('appError.title')}</h1>
          <pre
            style={{
              whiteSpace: 'pre-wrap',
              fontSize: 13,
              opacity: 0.9,
              lineHeight: 1.45,
              margin: 0,
              padding: 12,
              borderRadius: 10,
              background: 'rgba(255,255,255,0.06)',
            }}
          >
            {msg}
          </pre>
          <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
            <button
              type="button"
              onClick={() => window.location.reload()}
              style={{
                padding: '10px 16px',
                borderRadius: 10,
                border: 'none',
                fontWeight: 800,
                cursor: 'pointer',
                background: '#07fbb4',
                color: '#003825',
              }}
            >
              {i18n.t('appError.reload')}
            </button>
            <button
              type="button"
              onClick={() => {
                this.setState({ error: null })
                window.location.href = isStaffHost() ? '/' : '/app'
              }}
              style={{
                padding: '10px 16px',
                borderRadius: 10,
                border: '1px solid rgba(255,255,255,0.2)',
                fontWeight: 700,
                cursor: 'pointer',
                background: 'transparent',
                color: '#e9ecef',
              }}
            >
              {i18n.t('appError.home')}
            </button>
          </div>
        </div>
      )
    }
    return this.props.children
  }
}
