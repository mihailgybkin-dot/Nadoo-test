import { Suspense, useEffect } from 'react'
import { useTranslation } from 'react-i18next'
import { Routes, Route, Navigate, useNavigate } from 'react-router-dom'
import { AuthProvider, useAuth } from './auth'
import { MeProfileProvider } from './hooks/useMeProfile'
import Layout from './layout/Layout'
import AuthGate from './layout/AuthGate'
import RegisterRequest from './pages/RegisterRequest'
import RegisterConfirm from './pages/RegisterConfirm'
import LoginConfirm from './pages/LoginConfirm'
import ForgotPassword from './pages/ForgotPassword'
import SetPassword from './pages/SetPassword'
import PinSetup from './pages/PinSetup'
import AdminRouteGuard from './pages/admin/AdminRouteGuard'
import { Spinner } from './ui/Spinner'
import { lazyWithRetry } from './lib/lazyWithRetry'
import { AnalyticsConsent } from './components/AnalyticsConsent'
import { AppErrorBoundary } from './AppErrorBoundary'
import BrandWelcome from './components/BrandWelcome'

const Home = lazyWithRetry(() => import('./pages/Home'))
const Profile = lazyWithRetry(() => import('./pages/Profile'))
const ProfileReviews = lazyWithRetry(() => import('./pages/ProfileReviews'))
const MapPage = lazyWithRetry(() => import('./pages/MapPage'))
const RentalDetail = lazyWithRetry(() => import('./pages/RentalDetail'))
const TaskDetail = lazyWithRetry(() => import('./pages/TaskDetail'))
const CreateRental = lazyWithRetry(() => import('./pages/CreateRental'))
const EditRental = lazyWithRetry(() => import('./pages/EditRental'))
const CreateTask = lazyWithRetry(() => import('./pages/CreateTask'))
const EditTask = lazyWithRetry(() => import('./pages/EditTask'))
const Chats = lazyWithRetry(() => import('./pages/Chats'))
const ChatRoom = lazyWithRetry(() => import('./pages/ChatRoom'))
const Deals = lazyWithRetry(() => import('./pages/Deals'))
const DealDetail = lazyWithRetry(() => import('./pages/DealDetail'))
const ActiveRental = lazyWithRetry(() => import('./pages/ActiveRental'))

const AdminLayout = lazyWithRetry(() => import('./pages/admin/AdminLayout'))
const AdminDashboardPage = lazyWithRetry(() => import('./pages/admin/AdminDashboard'))
const AdminVerification = lazyWithRetry(() => import('./pages/admin/AdminVerification'))
const AdminUsers = lazyWithRetry(() => import('./pages/admin/AdminUsers'))
const AdminUserDetail = lazyWithRetry(() => import('./pages/admin/AdminUserDetail'))
const AdminDeals = lazyWithRetry(() => import('./pages/admin/AdminDeals'))
const AdminDealDetail = lazyWithRetry(() => import('./pages/admin/AdminDealDetail'))
const AdminInbox = lazyWithRetry(() => import('./pages/admin/AdminInbox'))
const AdminInboxDetail = lazyWithRetry(() => import('./pages/admin/AdminInboxDetail'))
const AdminErrors = lazyWithRetry(() => import('./pages/admin/AdminErrors'))
const AdminErrorDetail = lazyWithRetry(() => import('./pages/admin/AdminErrorDetail'))
const AdminSecurity = lazyWithRetry(() => import('./pages/admin/AdminSecurity'))
const AdminSecurityDetail = lazyWithRetry(() => import('./pages/admin/AdminSecurityDetail'))
const AdminListings = lazyWithRetry(() => import('./pages/admin/AdminListings'))
const AdminListingDetail = lazyWithRetry(() => import('./pages/admin/AdminListingDetail'))
const AdminPayouts = lazyWithRetry(() => import('./pages/admin/AdminPayouts'))
const AdminAudit = lazyWithRetry(() => import('./pages/admin/AdminAudit'))
const Verification = lazyWithRetry(() => import('./pages/Verification'))
const OfferSign = lazyWithRetry(() => import('./pages/OfferSign'))
const Wallet = lazyWithRetry(() => import('./pages/Wallet'))
const WalletTopUp = lazyWithRetry(() => import('./pages/WalletTopUp'))
const WalletWithdraw = lazyWithRetry(() => import('./pages/WalletWithdraw'))
const WalletBeneficiary = lazyWithRetry(() => import('./pages/WalletBeneficiary'))
const Rentals = lazyWithRetry(() => import('./pages/Rentals'))
const TaskListings = lazyWithRetry(() => import('./pages/TaskListings'))
const CreateListingHub = lazyWithRetry(() => import('./pages/CreateListingHub'))
const TaskExecutorConfirm = lazyWithRetry(() => import('./pages/TaskExecutorConfirm'))
const NadoMarket = lazyWithRetry(() => import('./pages/NadoMarket'))
const FamilyCabinet = lazyWithRetry(() => import('./pages/FamilyCabinet'))
const CreateFamilyTask = lazyWithRetry(() => import('./pages/CreateFamilyTask'))
const HeroSelect = lazyWithRetry(() => import('./pages/HeroSelect'))
const LandingCaptureHome = lazyWithRetry(() => import('./pages/marketing/LandingCaptureHome'))
const LandingCaptureWallet = lazyWithRetry(() => import('./pages/marketing/LandingCaptureWallet'))
const LandingCaptureTasks = lazyWithRetry(() => import('./pages/marketing/LandingCaptureTasks'))
const LandingCaptureRental = lazyWithRetry(() => import('./pages/marketing/LandingCaptureRental'))
const LandingCaptureChild = lazyWithRetry(() => import('./pages/marketing/LandingCaptureChild'))
const CoinSelect = lazyWithRetry(() => import('./pages/CoinSelect'))
const ChildCabinet = lazyWithRetry(() => import('./pages/ChildCabinet'))
const ChildOnboarding = lazyWithRetry(() => import('./pages/ChildOnboarding'))
const Legal = lazyWithRetry(() => import('./pages/Legal'))
const LegalDocumentView = lazyWithRetry(() => import('./pages/LegalDocumentView'))
const ChildWallet = lazyWithRetry(() => import('./pages/ChildWallet'))
const ChildRoom = lazyWithRetry(() => import('./pages/ChildRoom'))

function PrivateRoute({ children }: { children: React.ReactNode }) {
  const { token } = useAuth()
  if (!token) return <Navigate to="/app/auth/register-request" replace />
  return <>{children}</>
}

function AndroidBackHandler() {
  const navigate = useNavigate()
  useEffect(() => {
    let remove: (() => void) | undefined
    void (async () => {
      try {
        const { Capacitor } = await import('@capacitor/core')
        if (!Capacitor.isNativePlatform()) return
        const { App } = await import('@capacitor/app')
        const h = await App.addListener('backButton', () => {
          if (window.history.length > 1) navigate(-1)
          else void App.exitApp()
        })
        remove = () => void h.remove()
      } catch {
        /* ignore */
      }
    })()
    return () => {
      remove?.()
    }
  }, [navigate])
  return null
}

export default function App() {
  const { t } = useTranslation()
  return (
    <AppErrorBoundary>
      <BrandWelcome />
      <AuthProvider>
        <MeProfileProvider>
        <AndroidBackHandler />
        <AnalyticsConsent />
        <Suspense fallback={<div className="flex justify-center py-16"><Spinner size="lg" /></div>}>
        <Routes>
          <Route path="/app" element={<Layout />}>
          {/* Гость может смотреть */}
          <Route index element={<Home />} />
          <Route path="auth/register-request" element={<RegisterRequest />} />
          <Route path="auth/register-confirm" element={<RegisterConfirm />} />
          <Route path="auth/login-confirm" element={<LoginConfirm />} />
          <Route path="auth/forgot-password" element={<ForgotPassword />} />
          <Route path="auth/set-password" element={<PrivateRoute><SetPassword /></PrivateRoute>} />
          <Route path="auth/pin-setup" element={<PrivateRoute><PinSetup /></PrivateRoute>} />
          <Route path="rentals" element={<Rentals />} />
          <Route path="tasks" element={<TaskListings />} />
          <Route path="map" element={<MapPage />} />

          {/* Просят зарегистрироваться: детали и сделки */}
          <Route path="map/rental/:id" element={<AuthGate reason={t('gate.openRental')}><RentalDetail /></AuthGate>} />
          <Route path="map/task/:id" element={<AuthGate reason={t('gate.openTask')}><TaskDetail /></AuthGate>} />
          <Route path="rentals/:id" element={<AuthGate reason={t('gate.openRental')}><RentalDetail /></AuthGate>} />
          <Route path="tasks/:id" element={<AuthGate reason={t('gate.openTask')}><TaskDetail /></AuthGate>} />
          <Route path="tasks/:id/responses" element={<PrivateRoute><Navigate to=".." replace /></PrivateRoute>} />
          <Route path="tasks/:id/selected/:executorId" element={<PrivateRoute><TaskExecutorConfirm /></PrivateRoute>} />

          {/* Только после регистрации можно создавать/смотреть личные разделы */}
          <Route path="listings/rental/create" element={<AuthGate reason={t('gate.createRental')}><CreateRental /></AuthGate>} />
          <Route path="listings/rental/:id/edit" element={<AuthGate reason={t('gate.editRental')}><EditRental /></AuthGate>} />
          <Route path="listings/task/create" element={<AuthGate reason={t('gate.createTask')}><CreateTask /></AuthGate>} />
          <Route path="listings/task/:id/edit" element={<AuthGate reason={t('gate.editTask')}><EditTask /></AuthGate>} />
          <Route path="create" element={<AuthGate reason={t('gate.createListing')}><CreateListingHub /></AuthGate>} />
          <Route path="profile" element={<AuthGate reason={t('gate.profile')}><Profile /></AuthGate>} />
          <Route path="profile/reviews" element={<AuthGate reason={t('gate.profile')}><ProfileReviews /></AuthGate>} />
          <Route path="wallet" element={<AuthGate reason={t('gate.cabinet')}><Wallet /></AuthGate>} />
          <Route path="wallet/topup" element={<AuthGate reason={t('gate.cabinet')}><WalletTopUp /></AuthGate>} />
          <Route path="wallet/withdraw" element={<AuthGate reason={t('gate.cabinet')}><WalletWithdraw /></AuthGate>} />
          <Route path="wallet/beneficiary" element={<AuthGate reason={t('gate.cabinet')}><WalletBeneficiary /></AuthGate>} />
          <Route path="chats" element={<AuthGate><Chats /></AuthGate>} />
          <Route path="chats/:chatId" element={<AuthGate><ChatRoom /></AuthGate>} />
          <Route path="deals" element={<AuthGate><Deals /></AuthGate>} />
          <Route path="deals/:dealId" element={<AuthGate><DealDetail /></AuthGate>} />
          <Route path="rentals/active/:dealId" element={<AuthGate><ActiveRental /></AuthGate>} />
          <Route path="verification" element={<AuthGate><Verification /></AuthGate>} />
          <Route path="offers/sign" element={<AuthGate><OfferSign /></AuthGate>} />
          <Route path="legal" element={<Legal />} />
          <Route path="legal/:docId" element={<LegalDocumentView />} />
          <Route path="ceo/dashboard" element={<Navigate to="/app/admin" replace />} />
          <Route
            path="admin"
            element={
              <PrivateRoute>
                <AdminRouteGuard>
                  <Suspense fallback={<div className="flex justify-center py-16"><Spinner size="lg" /></div>}>
                    <AdminLayout />
                  </Suspense>
                </AdminRouteGuard>
              </PrivateRoute>
            }
          >
            <Route
              index
              element={
                <Suspense fallback={<Spinner />}>
                  <AdminDashboardPage />
                </Suspense>
              }
            />
            <Route
              path="listings"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminListings />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="listings/:listingType/:listingId"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminListingDetail />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="payouts"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminPayouts />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="audit"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminAudit />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="verification"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminVerification />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="users"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminUsers />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="users/:userId"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminUserDetail />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="deals"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminDeals />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="deals/:dealId"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminDealDetail />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="inbox"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminInbox />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="inbox/:incidentId"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminInboxDetail />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="errors"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminErrors />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="errors/:reportId"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminErrorDetail />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="security"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminSecurity />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
            <Route
              path="security/:eventId"
              element={
                <AdminRouteGuard requireFullAdmin>
                  <Suspense fallback={<Spinner />}>
                    <AdminSecurityDetail />
                  </Suspense>
                </AdminRouteGuard>
              }
            />
          </Route>
          <Route path="nado-market" element={<AuthGate><NadoMarket /></AuthGate>} />
          <Route path="family" element={<AuthGate><FamilyCabinet /></AuthGate>} />
          <Route path="family/tasks" element={<AuthGate><FamilyCabinet /></AuthGate>} />
          <Route path="family/create-task" element={<AuthGate><CreateFamilyTask /></AuthGate>} />
          <Route path="child" element={<AuthGate><ChildCabinet /></AuthGate>} />
          <Route path="child/room" element={<AuthGate><ChildRoom /></AuthGate>} />
          <Route path="child/onboarding" element={<AuthGate><ChildOnboarding /></AuthGate>} />
          <Route path="child/wallet" element={<AuthGate><ChildWallet /></AuthGate>} />
          <Route path="hero" element={<AuthGate><HeroSelect /></AuthGate>} />
          <Route path="coin" element={<AuthGate><CoinSelect /></AuthGate>} />
          </Route>
          <Route path="/preview/landing/home" element={<LandingCaptureHome />} />
          <Route path="/preview/landing/tasks" element={<LandingCaptureTasks />} />
          <Route path="/preview/landing/rental" element={<LandingCaptureRental />} />
          <Route path="/preview/landing/wallet" element={<LandingCaptureWallet />} />
          <Route path="/preview/landing/child" element={<LandingCaptureChild />} />
          <Route path="/" element={<Navigate to="/app" replace />} />
          <Route path="*" element={<Navigate to="/app" replace />} />
        </Routes>
        </Suspense>
        </MeProfileProvider>
      </AuthProvider>
    </AppErrorBoundary>
  )
}
