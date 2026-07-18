import { lazy, Suspense, useEffect } from 'react'
import { Routes, Route, Navigate, useNavigate } from 'react-router-dom'
import { AuthProvider, useAuth } from './auth'
import Layout from './layout/Layout'
import AuthGate from './layout/AuthGate'
import Home from './pages/Home'
import RegisterRequest from './pages/RegisterRequest'
import RegisterConfirm from './pages/RegisterConfirm'
import LoginConfirm from './pages/LoginConfirm'
import ForgotPassword from './pages/ForgotPassword'
import SetPassword from './pages/SetPassword'
import PinSetup from './pages/PinSetup'
import Profile from './pages/Profile'
import ProfileReviews from './pages/ProfileReviews'
import MapPage from './pages/MapPage'
import RentalDetail from './pages/RentalDetail'
import TaskDetail from './pages/TaskDetail'
import CreateRental from './pages/CreateRental'
import EditRental from './pages/EditRental'
import CreateTask from './pages/CreateTask'
import EditTask from './pages/EditTask'
import Chats from './pages/Chats'
import ChatRoom from './pages/ChatRoom'
import Deals from './pages/Deals'
import DealDetail from './pages/DealDetail'
import ActiveRental from './pages/ActiveRental'
import AdminRouteGuard from './pages/admin/AdminRouteGuard'
import { Spinner } from './ui/Spinner'

const AdminLayout = lazy(() => import('./pages/admin/AdminLayout'))
const AdminDashboardPage = lazy(() => import('./pages/admin/AdminDashboard'))
const AdminVerification = lazy(() => import('./pages/admin/AdminVerification'))
const AdminUsers = lazy(() => import('./pages/admin/AdminUsers'))
const AdminUserDetail = lazy(() => import('./pages/admin/AdminUserDetail'))
const AdminDeals = lazy(() => import('./pages/admin/AdminDeals'))
const AdminDealDetail = lazy(() => import('./pages/admin/AdminDealDetail'))
const AdminListings = lazy(() => import('./pages/admin/AdminListings'))
const AdminListingDetail = lazy(() => import('./pages/admin/AdminListingDetail'))
const AdminPayouts = lazy(() => import('./pages/admin/AdminPayouts'))
const AdminAudit = lazy(() => import('./pages/admin/AdminAudit'))
import Verification from './pages/Verification'
import OfferSign from './pages/OfferSign'
import Wallet from './pages/Wallet'
import WalletTopUp from './pages/WalletTopUp'
import WalletWithdraw from './pages/WalletWithdraw'
import WalletBeneficiary from './pages/WalletBeneficiary'
import Rentals from './pages/Rentals'
import TaskListings from './pages/TaskListings'
import CreateListingHub from './pages/CreateListingHub'
import TaskExecutorConfirm from './pages/TaskExecutorConfirm'
import NadoMarket from './pages/NadoMarket'
import FamilyCabinet from './pages/FamilyCabinet'
import CreateFamilyTask from './pages/CreateFamilyTask'
import HeroSelect from './pages/HeroSelect'
import LandingCaptureHome from './pages/marketing/LandingCaptureHome'
import LandingCaptureWallet from './pages/marketing/LandingCaptureWallet'
import LandingCaptureTasks from './pages/marketing/LandingCaptureTasks'
import LandingCaptureRental from './pages/marketing/LandingCaptureRental'
import LandingCaptureChild from './pages/marketing/LandingCaptureChild'
import CoinSelect from './pages/CoinSelect'
import ChildCabinet from './pages/ChildCabinet'
import ChildOnboarding from './pages/ChildOnboarding'
import Legal from './pages/Legal'
import LegalDocumentView from './pages/LegalDocumentView'
import ChildWallet from './pages/ChildWallet'

import { AppErrorBoundary } from './AppErrorBoundary'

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
  return (
    <AppErrorBoundary>
      <AuthProvider>
        <AndroidBackHandler />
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
          <Route path="map/rental/:id" element={<AuthGate reason="Чтобы открыть аренду — зарегистрируйтесь."><RentalDetail /></AuthGate>} />
          <Route path="map/task/:id" element={<AuthGate reason="Чтобы открыть задание — зарегистрируйтесь."><TaskDetail /></AuthGate>} />
          <Route path="rentals/:id" element={<AuthGate reason="Чтобы открыть аренду — зарегистрируйтесь."><RentalDetail /></AuthGate>} />
          <Route path="tasks/:id" element={<AuthGate reason="Чтобы открыть задание — зарегистрируйтесь."><TaskDetail /></AuthGate>} />
          <Route path="tasks/:id/responses" element={<PrivateRoute><Navigate to=".." replace /></PrivateRoute>} />
          <Route path="tasks/:id/selected/:executorId" element={<PrivateRoute><TaskExecutorConfirm /></PrivateRoute>} />

          {/* Только после регистрации можно создавать/смотреть личные разделы */}
          <Route path="listings/rental/create" element={<AuthGate reason="Создавать аренду могут только зарегистрированные."><CreateRental /></AuthGate>} />
          <Route path="listings/rental/:id/edit" element={<AuthGate reason="Редактировать аренду могут только владельцы."><EditRental /></AuthGate>} />
          <Route path="listings/task/create" element={<AuthGate reason="Создавать задания могут только зарегистрированные."><CreateTask /></AuthGate>} />
          <Route path="listings/task/:id/edit" element={<AuthGate reason="Редактировать задания могут только заказчики."><EditTask /></AuthGate>} />
          <Route path="create" element={<AuthGate reason="Создавать объявления могут только зарегистрированные."><CreateListingHub /></AuthGate>} />
          <Route path="profile" element={<AuthGate reason="Вход в личный кабинет — после регистрации."><Profile /></AuthGate>} />
          <Route path="profile/reviews" element={<AuthGate reason="Вход в личный кабинет — после регистрации."><ProfileReviews /></AuthGate>} />
          <Route path="wallet" element={<AuthGate reason="Кошелёк доступен только зарегистрированным."><Wallet /></AuthGate>} />
          <Route path="wallet/topup" element={<AuthGate reason="Кошелёк доступен только зарегистрированным."><WalletTopUp /></AuthGate>} />
          <Route path="wallet/withdraw" element={<AuthGate reason="Кошелёк доступен только зарегистрированным."><WalletWithdraw /></AuthGate>} />
          <Route path="wallet/beneficiary" element={<AuthGate reason="Кошелёк доступен только зарегистрированным."><WalletBeneficiary /></AuthGate>} />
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
          </Route>
          <Route path="nado-market" element={<AuthGate><NadoMarket /></AuthGate>} />
          <Route path="family" element={<AuthGate><FamilyCabinet /></AuthGate>} />
          <Route path="family/tasks" element={<AuthGate><FamilyCabinet /></AuthGate>} />
          <Route path="family/create-task" element={<AuthGate><CreateFamilyTask /></AuthGate>} />
          <Route path="child" element={<AuthGate><ChildCabinet /></AuthGate>} />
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
      </AuthProvider>
    </AppErrorBoundary>
  )
}
