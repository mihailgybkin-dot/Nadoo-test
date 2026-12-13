/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_APP_URL: string
  readonly VITE_API_BASE_URL: string
  readonly VITE_YANDEX_MAPS_API_KEY: string
  readonly VITE_2GIS_KEY: string
  readonly VITE_2GIS_MAPS_API_KEY: string
  readonly VITE_METRIKA_ID: string
  readonly VITE_MAILRU_COUNTER_ID: string
  readonly VITE_2GIS_STYLE_ID: string
  readonly VITE_2GIS_REMOTE_STYLE_ID: string
  readonly VITE_2GIS_REMOTE_STYLE_ID_LIGHT: string
  readonly VITE_2GIS_REMOTE_STYLE_ID_LIGHT: string
  readonly VITE_VKID_APP_ID: string
  readonly VITE_VKID_REDIRECT_URL: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
