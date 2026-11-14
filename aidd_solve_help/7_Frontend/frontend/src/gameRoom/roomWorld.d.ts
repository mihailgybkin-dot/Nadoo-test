export function startChildRoom(
  root: HTMLElement,
  options: {
    modelUrl: (file: string) => string
    wsUrl: string
    token: string
    character?: string
  },
): { keys: Record<string, boolean>; destroy: () => void }
