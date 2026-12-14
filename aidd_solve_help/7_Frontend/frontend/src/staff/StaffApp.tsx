import { Suspense, useEffect, type ReactNode } from 'react'
import { Navigate, Route, Routes, useLocation } from 'react-router-dom'
import { legacyAdminToStaffPath } from '../lib/adminPaths'
import { lazyWithRetry } from '../lib/lazyWithRetry'
import AdminRouteGuard from '../pages/admin/AdminRouteGuard'
import { Spinner } from '../ui/Spinner'
import { StaffAuthProvider } from './StaffAuthContext'
import StaffLogin from './StaffLogin'
import StaffSetPassword from './StaffSetPassword'
import StaffShell from './StaffShell'
import './staff.css'

const AdminDashboardPage = lazyWithRetry(() => import('../pages/admin/AdminDashboard'))
const AdminListings = lazyWithRetry(() => import('../pages/admin/AdminListings'))
const AdminListingDetail = lazyWithRetry(() => import('../pages/admin/AdminListingDetail'))
const AdminVerification = lazyWithRetry(() => import('../pages/admin/AdminVerification'))
const AdminUsers = lazyWithRetry(() => import('../pages/admin/AdminUsers'))
const AdminUserDetail = lazyWithRetry(() => import('../pages/admin/AdminUserDetail'))
const AdminDeals = lazyWithRetry(() => import('../pages/admin/AdminDeals'))
const AdminDealDetail = lazyWithRetry(() => import('../pages/admin/AdminDealDetail'))
const AdminInbox = lazyWithRetry(() => import('../pages/admin/AdminInbox'))
const AdminInboxDetail = lazyWithRetry(() => import('../pages/admin/AdminInboxDetail'))
const AdminErrors = lazyWithRetry(() => import('../pages/admin/AdminErrors'))
const AdminErrorDetail = lazyWithRetry(() => import('../pages/admin/AdminErrorDetail'))
const AdminSecurity = lazyWithRetry(() => import('../pages/admin/AdminSecurity'))
const AdminSecurityDetail = lazyWithRetry(() => import('../pages/admin/AdminSecurityDetail'))
const AdminPayouts = lazyWithRetry(() => import('../pages/admin/AdminPayouts'))
const AdminAudit = lazyWithRetry(() => import('../pages/admin/AdminAudit'))
const AdminStaff = lazyWithRetry(() => import('../pages/admin/AdminStaff'))
const AdminStaffDetail = lazyWithRetry(() => import('../pages/admin/AdminStaffDetail'))

const pageFallback = (
  <div className="staff-center">
    <Spinner size="lg" />
  </div>
)

function Section({ name, children }: { name: string; children: ReactNode }) {
  return (
    <AdminRouteGuard section={name}>
      <Suspense fallback={pageFallback}>{children}</Suspense>
    </AdminRouteGuard>
  )
}

function LegacyAdminRedirect() {
  const { pathname, search } = useLocation()
  return <Navigate to={legacyAdminToStaffPath(pathname, search)} replace />
}

// До первого рендера, чтобы не мигала пользовательская палитра.
if (typeof document !== 'undefined') document.documentElement.classList.add('staff-host')

/** Служебный хост не индексируется и не должен выглядеть как пользовательское приложение. */
function useStaffDocument() {
  useEffect(() => {
    const prevTitle = document.title
    document.title = 'Nadoo · Админ-панель'
    let meta = document.querySelector('meta[name="robots"]') as HTMLMetaElement | null
    const created = !meta
    if (!meta) {
      meta = document.createElement('meta')
      meta.name = 'robots'
      document.head.appendChild(meta)
    }
    const prevContent = meta.content
    meta.content = 'noindex, nofollow'
    return () => {
      document.title = prevTitle
      if (created) meta?.remove()
      else if (meta) meta.content = prevContent
    }
  }, [])
}

export default function StaffApp() {
  useStaffDocument()
  return (
    <StaffAuthProvider>
      <Routes>
        <Route path="/login" element={<StaffLogin />} />
        <Route path="/set-password" element={<StaffSetPassword />} />
        <Route path="/app/admin/*" element={<LegacyAdminRedirect />} />
        <Route path="/app/admin" element={<LegacyAdminRedirect />} />
        <Route
          path="/"
          element={
            <AdminRouteGuard>
              <StaffShell />
            </AdminRouteGuard>
          }
        >
          <Route index element={<Section name="dashboard"><AdminDashboardPage /></Section>} />
          <Route path="listings" element={<Section name="listings"><AdminListings /></Section>} />
          <Route path="listings/:listingType/:listingId" element={<Section name="listings"><AdminListingDetail /></Section>} />
          <Route path="verification" element={<Section name="verification"><AdminVerification /></Section>} />
          <Route path="users" element={<Section name="users"><AdminUsers /></Section>} />
          <Route path="users/:userId" element={<Section name="users"><AdminUserDetail /></Section>} />
          <Route path="deals" element={<Section name="deals"><AdminDeals /></Section>} />
          <Route path="deals/:dealId" element={<Section name="deals"><AdminDealDetail /></Section>} />
          <Route path="inbox" element={<Section name="inbox"><AdminInbox /></Section>} />
          <Route path="inbox/:incidentId" element={<Section name="inbox"><AdminInboxDetail /></Section>} />
          <Route path="errors" element={<Section name="errors"><AdminErrors /></Section>} />
          <Route path="errors/:reportId" element={<Section name="errors"><AdminErrorDetail /></Section>} />
          <Route path="security" element={<Section name="security"><AdminSecurity /></Section>} />
          <Route path="security/:eventId" element={<Section name="security"><AdminSecurityDetail /></Section>} />
          <Route path="payouts" element={<Section name="payouts"><AdminPayouts /></Section>} />
          <Route path="audit" element={<Section name="audit"><AdminAudit /></Section>} />
          <Route path="staff" element={<Section name="staff"><AdminStaff /></Section>} />
          <Route path="staff/:staffId" element={<Section name="staff"><AdminStaffDetail /></Section>} />
        </Route>
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </StaffAuthProvider>
  )
}
