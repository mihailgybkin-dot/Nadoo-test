import { useEffect } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { useAuth } from '../auth'
import { Spinner } from '../ui/Spinner'
import { Icon } from '../ui/Icon'

export default function OAuthCallback() {
  const [searchParams] = useSearchParams()
  const { setAuth } = useAuth()
  const navigate = useNavigate()

  const token = searchParams.get('token')
  const error = searchParams.get('oauth_error')

  useEffect(() => {
    if (error) {
      navigate('/app/auth/register-request', { state: { oauthError: error }, replace: true })
      return
    }
    if (token) {
      setAuth(token)
      navigate('/app/profile', { replace: true })
      return
    }
    navigate('/app/auth/register-request', { replace: true })
  }, [token, error, setAuth, navigate])

  return (
    <div className="flex items-center justify-center py-20">
      {error ? (
        <div className="glass-panel rounded-xl p-md text-center max-w-sm">
          <Icon name="error" size={36} className="text-red-400 mx-auto mb-2" />
          <p className="text-sm text-red-300">Не удалось войти через Google. Попробуйте снова.</p>
        </div>
      ) : (
        <Spinner size="lg" />
      )}
    </div>
  )
}
