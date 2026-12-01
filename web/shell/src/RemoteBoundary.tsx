import { Component, Suspense, type ErrorInfo, type ReactNode } from 'react';

interface BoundaryState {
  error: Error | null;
}

/**
 * Catches a remote that failed to load (server down, network error, bad version) or that throws
 * while rendering, so the rest of the shell keeps working.
 */
class ErrorBoundary extends Component<{ name: string; children: ReactNode }, BoundaryState> {
  state: BoundaryState = { error: null };

  static getDerivedStateFromError(error: Error): BoundaryState {
    return { error };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error(`Remote "${this.props.name}" failed`, error, info.componentStack);
  }

  render() {
    if (this.state.error) {
      return (
        <div role="alert" className="card card--error">
          <h2>{this.props.name} is temporarily unavailable</h2>
          <p>The rest of the portal still works. You can try again.</p>
          <button type="button" onClick={() => this.setState({ error: null })}>
            Retry
          </button>
        </div>
      );
    }
    return this.props.children;
  }
}

export function RemoteBoundary({ name, children }: { name: string; children: ReactNode }) {
  return (
    <ErrorBoundary name={name}>
      <Suspense fallback={<div className="skeleton" aria-busy="true" aria-label={`Loading ${name}`} />}>
        {children}
      </Suspense>
    </ErrorBoundary>
  );
}
