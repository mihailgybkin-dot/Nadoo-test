import { Component, type ReactNode } from 'react'

type Props = { children: ReactNode; onError?: () => void }
type State = { failed: boolean }

export class GlbErrorBoundary extends Component<Props, State> {
  state: State = { failed: false }

  static getDerivedStateFromError(): State {
    return { failed: true }
  }

  componentDidCatch(err: unknown) {
    console.warn('[hero3d] render failed', err)
    this.props.onError?.()
  }

  render() {
    if (this.state.failed) return null
    return this.props.children
  }
}
