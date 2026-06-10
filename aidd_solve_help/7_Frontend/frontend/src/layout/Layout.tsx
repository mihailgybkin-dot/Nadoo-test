import { Outlet, useLocation } from 'react-router-dom'
import AppHeader from './AppHeader'
import BottomNav from './BottomNav'
import ChildBottomNav from './ChildBottomNav'
import ChildRouteGuard from './ChildRouteGuard'
import { useMeProfile } from '../hooks/useMeProfile'
import { useAuth } from '../auth'

const HIDE_BOTTOM_NAV_ON = ['/app/auth/', '/app/offers/sign', '/app/child/onboarding']
const HIDE_APP_HEADER_ON = ['/app/offers/sign', '/app/child/onboarding']

function isOfferSignPage(pathname: string): boolean {
  return pathname.startsWith('/app/offers/sign')
}

function isLegalDocumentPage(pathname: string): boolean {
  return (
    /^\/app\/legal(\/[^/]+)?$/.test(pathname) || /^\/legal(\/[^/]+)?$/.test(pathname)
  )
}

const FULLSCREEN_PAGES = ['/app']

export default function Layout() {
  const location = useLocation()
  const { token } = useAuth()
  const { isChild, loading: profileLoading } = useMeProfile()
  const isLegalDoc = isLegalDocumentPage(location.pathname)
  const isOfferSign = isOfferSignPage(location.pathname)
  const hideBottom = HIDE_BOTTOM_NAV_ON.some((p) => location.pathname.startsWith(p)) || isLegalDoc || isOfferSign
  const hideHeader = HIDE_APP_HEADER_ON.some((p) => location.pathname.startsWith(p)) || isLegalDoc
  const isFullscreen = FULLSCREEN_PAGES.some((p) => location.pathname === p)
  const showChildNav = !!token && !profileLoading && isChild && !hideBottom
  const isFullHeightPage = isLegalDoc || isOfferSign

  return (
    <div className="h-[100dvh] w-full flex flex-col overflow-hidden bg-background text-on-background relative">
      {!hideHeader && <AppHeader />}

      {isFullscreen ? (
        <main
          className="absolute inset-0 z-0 flex flex-col"
          style={{
            paddingTop: hideHeader ? 0 : 56,
            paddingBottom: hideBottom ? 0 : 'calc(80px + env(safe-area-inset-bottom, 0px))',
          }}
        >
          <ChildRouteGuard>
            <Outlet />
          </ChildRouteGuard>
        </main>
      ) : (
        <main
          className={`flex-1 min-h-0 flex flex-col ${isFullHeightPage ? 'overflow-hidden' : 'overflow-y-auto'}`}
          style={{
            paddingTop: hideHeader ? 0 : 56,
            paddingBottom: hideBottom ? 0 : 'calc(80px + env(safe-area-inset-bottom, 0px))',
            WebkitOverflowScrolling: 'touch',
          }}
        >
          <ChildRouteGuard>
            <Outlet />
          </ChildRouteGuard>
        </main>
      )}

      {!hideBottom && (showChildNav ? <ChildBottomNav /> : <BottomNav />)}
    </div>
  )
}
