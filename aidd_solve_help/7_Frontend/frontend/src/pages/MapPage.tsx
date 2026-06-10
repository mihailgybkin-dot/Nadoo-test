import { useEffect, useMemo, useRef, useState } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { Title, Paper, Stack, Anchor, Button, Group, Alert, Box, Text, Badge } from '@mantine/core'
import { api } from '../auth'
import { Map2GIS, type Map2GISMarker } from '../components/map/Map2GIS'
import { listingPreviewUrl, mediaSrcForDisplay } from '../lib/rentalPreviewUrl'
import { bboxFromCenterZoom } from '../lib/homeMapViewport'
import { getCurrentMapPosition } from '../lib/nativeGeo'

type RentalSummary = {
  id: string
  title: string
  latitude: number
  longitude: number
  price_per_period: number
  primary_image_url?: string
  primaryImageUrl?: string
  media_urls?: string[]
}
type TaskSummary = { id: string; description: string; latitude: number; longitude: number; reward_amount: number }
type DealSummary = { id: string; deal_type: string; status: string; rental_listing_id?: string; task_listing_id?: string }

const DEFAULT_CENTER: [number, number] = [55.751574, 37.573856]
const DEFAULT_ZOOM = 12
const ZOOM_TO_FIRST = 17
const STORAGE_KEY = 'nadoo_map_view_v1'

export default function MapPage() {
  const location = useLocation()
  const [rentals, setRentals] = useState<RentalSummary[]>([])
  const [tasks, setTasks] = useState<TaskSummary[]>([])
  const [deals, setDeals] = useState<DealSummary[]>([])
  const [error, setError] = useState('')
  const [selected, setSelected] = useState<{ kind: 'rental' | 'task'; id: string } | null>(null)
  const [mapCenter, setMapCenter] = useState<[number, number]>(DEFAULT_CENTER)
  const [mapZoom, setMapZoom] = useState(DEFAULT_ZOOM)
  const [geoStatus, setGeoStatus] = useState<'idle' | 'loading' | 'ok' | 'denied'>('idle')
  const didAutoFocusRef = useRef(false)

  useEffect(() => {
    // Восстановить последний центр/зум (между переходами по SPA).
    try {
      const raw = sessionStorage.getItem(STORAGE_KEY)
      if (raw) {
        const v = JSON.parse(raw) as { center?: [number, number]; zoom?: number }
        if (Array.isArray(v.center) && v.center.length === 2) setMapCenter([Number(v.center[0]), Number(v.center[1])])
        if (typeof v.zoom === 'number' && Number.isFinite(v.zoom)) setMapZoom(v.zoom)
      }
    } catch {
      /* ignore */
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  useEffect(() => {
    try {
      sessionStorage.setItem(STORAGE_KEY, JSON.stringify({ center: mapCenter, zoom: mapZoom }))
    } catch {
      /* ignore */
    }
  }, [mapCenter, mapZoom])

  // Геолокация: центрируемся на пользователе, чтобы сразу видеть ближайшие объявления.
  useEffect(() => {
    let cancelled = false
    setGeoStatus('loading')
    void (async () => {
      const pos = await getCurrentMapPosition({ timeoutMs: 12_000 })
      if (cancelled) return
      if (!pos) {
        setGeoStatus('denied')
        return
      }
      const c: [number, number] = [pos.latitude, pos.longitude]
      setMapCenter(c)
      setMapZoom(14)
      setGeoStatus('ok')
      didAutoFocusRef.current = true
    })()
    return () => { cancelled = true }
  }, [])

  const bbox = useMemo(() => bboxFromCenterZoom(mapCenter[0], mapCenter[1], mapZoom, 560, 560), [mapCenter, mapZoom])

  useEffect(() => {
    setError('')
    const q = `lat_min=${bbox.latMin}&lat_max=${bbox.latMax}&lon_min=${bbox.lonMin}&lon_max=${bbox.lonMax}`
    let cancelled = false
    const id = window.setTimeout(() => {
      Promise.all([
        api.get<RentalSummary[]>(`/v1/rental-listings?${q}`).catch(() => []),
        api.get<TaskSummary[]>(`/v1/task-listings?${q}`).catch(() => []),
        api.get<DealSummary[]>('/v1/deals').catch(() => []),
      ])
        .then(([r, t, d]) => {
          if (cancelled) return
          setRentals(r ?? [])
          setTasks(t ?? [])
          setDeals(d ?? [])
        })
        .catch((e: Error) => { if (!cancelled) setError(e.message) })
    }, 200)
    return () => {
      cancelled = true
      window.clearTimeout(id)
    }
  }, [bbox.latMin, bbox.latMax, bbox.lonMin, bbox.lonMax, location.pathname, location.key])

  const statusWeight = (s: string) => {
    if (s === 'active' || s === 'completed') return 3
    if (s === 'draft') return 2
    return 1
  }

  const pickHigherStatus = (current: string | undefined, next: string) =>
    !current || statusWeight(next) > statusWeight(current) ? next : current

  const rentalStatusById: Record<string, string> = {}
  const taskStatusById: Record<string, string> = {}
  deals.forEach((d) => {
    if (d.rental_listing_id) {
      rentalStatusById[d.rental_listing_id] = pickHigherStatus(rentalStatusById[d.rental_listing_id], d.status)
    }
    if (d.task_listing_id) {
      taskStatusById[d.task_listing_id] = pickHigherStatus(taskStatusById[d.task_listing_id], d.status)
    }
  })

  const toStatusUi = (dealStatus?: string, kind: 'rental' | 'task' = 'rental') => {
    if (dealStatus === 'draft') return { label: 'Забронировано', color: 'yellow', dimmed: true }
    if (dealStatus === 'active' || dealStatus === 'completed') return { label: 'Оплачено', color: 'gray', dimmed: true }
    return kind === 'rental'
      ? { label: 'Доступно', color: 'green', dimmed: false }
      : { label: 'Открыто', color: 'blue', dimmed: false }
  }

  const selectedRental = selected?.kind === 'rental' ? rentals.find((r) => r.id === selected.id) : undefined
  const selectedTask = selected?.kind === 'task' ? tasks.find((t) => t.id === selected.id) : undefined
  const selectedListing = selectedRental ?? selectedTask
  const centerForMap: [number, number] = selectedListing
    ? [selectedListing.latitude, selectedListing.longitude]
    : mapCenter
  const zoomForMap = selectedListing ? ZOOM_TO_FIRST : mapZoom

  const cardsBlock = (
    <Box style={{ width: '100%', minWidth: 0 }}>
      <Title order={4} mb="sm">Аренда</Title>
      <Stack gap="sm">
        {rentals.map((r) => {
          const statusUi = toStatusUi(rentalStatusById[r.id], 'rental')
          const thumb = mediaSrcForDisplay(listingPreviewUrl(r))
          return (
            <Paper
              key={r.id}
              p="md"
              radius="md"
              withBorder
              onClick={() => setSelected({ kind: 'rental', id: r.id })}
              style={{ cursor: 'pointer', backgroundColor: statusUi.dimmed ? '#f3f4f6' : undefined }}
            >
              <Group justify="space-between" align="flex-start" wrap="nowrap" gap="sm">
                {thumb ? (
                  <Box
                    style={{
                      width: 56,
                      height: 56,
                      borderRadius: 10,
                      overflow: 'hidden',
                      flexShrink: 0,
                      background: '#f1f3f5',
                    }}
                  >
                    <img src={thumb} alt="" style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
                  </Box>
                ) : null}
                <Box style={{ flex: 1, minWidth: 0 }}>
                  <Group justify="space-between" align="center" wrap="nowrap">
                    <Text fw={600} lineClamp={2}>{r.title}</Text>
                    <Badge color={statusUi.color} variant="light">{statusUi.label}</Badge>
                  </Group>
                  <Text size="sm" c="dimmed">Цена за период: {r.price_per_period} ₽</Text>
                  <Anchor component={Link} to={`/app/map/rental/${r.id}`}>Сделать заказ</Anchor>
                </Box>
              </Group>
            </Paper>
          )
        })}
        {rentals.length === 0 && <Text size="sm" c="dimmed">Нет объявлений аренды</Text>}
      </Stack>

      <Title order={4} mt="lg" mb="sm">Задания</Title>
      <Stack gap="sm">
        {tasks.map((t) => {
          const statusUi = toStatusUi(taskStatusById[t.id], 'task')
          return (
            <Paper
              key={t.id}
              p="md"
              radius="md"
              withBorder
              onClick={() => setSelected({ kind: 'task', id: t.id })}
              style={{ cursor: 'pointer', backgroundColor: statusUi.dimmed ? '#f3f4f6' : undefined }}
            >
              <Group justify="space-between" align="center" wrap="nowrap">
                <Text fw={600} size="sm">Задание</Text>
                <Badge color={statusUi.color} variant="light">{statusUi.label}</Badge>
              </Group>
              <Text lineClamp={2}>{t.description || '—'}</Text>
              <Text size="sm" c="dimmed">Вознаграждение: {t.reward_amount} ₽</Text>
              <Anchor component={Link} to={`/app/map/task/${t.id}`}>Открыть карточку задания</Anchor>
            </Paper>
          )
        })}
        {tasks.length === 0 && <Text size="sm" c="dimmed">Нет объявлений заданий</Text>}
      </Stack>
    </Box>
  )

  const dg2Markers: Map2GISMarker[] = [
    ...rentals.map((r) => ({
      id: r.id,
      latitude: r.latitude,
      longitude: r.longitude,
      kind: 'rental' as const,
      iconUrl: mediaSrcForDisplay(listingPreviewUrl(r)),
    })),
    ...tasks.map((t) => ({ id: t.id, latitude: t.latitude, longitude: t.longitude, kind: 'task' as const })),
  ]

  return (
    <Stack gap="md">
      <Title order={2}>Объявления</Title>
      <Group>
        <Button component={Link} to="/app/listings/rental/create" variant="light">Создать объявление аренды</Button>
        <Button component={Link} to="/app/listings/task/create" variant="light">Создать объявление задания</Button>
        {selectedListing && (
          <Button variant="default" onClick={() => setSelected(null)}>
            Снять выделение на карте
          </Button>
        )}
        <Button
          variant="light"
          onClick={() => {
            setGeoStatus('loading')
            void getCurrentMapPosition({ timeoutMs: 12_000 }).then((p) => {
              if (!p) { setGeoStatus('denied'); return }
              setMapCenter([p.latitude, p.longitude])
              setMapZoom(14)
              setGeoStatus('ok')
            })
          }}
        >
          Моё местоположение {geoStatus === 'denied' ? '(нет доступа)' : ''}
        </Button>
      </Group>
      {error && <Alert color="red" title="Ошибка">{error}</Alert>}

      {selectedListing ? (
        <Group align="flex-start" style={{ width: '100%' }} wrap="wrap" grow>
          {cardsBlock}
          <Box style={{ width: '100%', minWidth: 280, flex: '1 1 320px' }}>
            <Text size="sm" c="dimmed" mb="xs">
              Карта 2GIS: выберите маркер или строку в списке.
            </Text>
            <Paper radius="md" withBorder style={{ overflow: 'hidden' }}>
              <Map2GIS
                center={centerForMap}
                zoom={zoomForMap}
                markers={dg2Markers}
                height={420}
                onMarkerClick={(m) => {
                  const r = rentals.find((x) => x.id === m.id)
                  const t = tasks.find((x) => x.id === m.id)
                  setSelected(r ? { kind: 'rental', id: m.id } : t ? { kind: 'task', id: m.id } : null)
                }}
                onViewportChange={(c, z) => {
                  // Не мешаем, если пользователь смотрит на выбранное объявление.
                  if (selectedListing) return
                  setMapCenter(c)
                  setMapZoom(z)
                }}
              />
            </Paper>
          </Box>
        </Group>
      ) : (
        cardsBlock
      )}

      {!selectedListing && (
        <Box style={{ width: '100%' }}>
          <Title order={4} mb="sm">Карта 2GIS</Title>
          <Paper radius="md" withBorder style={{ overflow: 'hidden' }}>
            <Map2GIS
              center={mapCenter}
              zoom={mapZoom}
              markers={dg2Markers}
              onMarkerClick={(m) => {
                const r = rentals.find((x) => x.id === m.id)
                const t = tasks.find((x) => x.id === m.id)
                setSelected(r ? { kind: 'rental', id: m.id } : t ? { kind: 'task', id: m.id } : null)
              }}
              onViewportChange={(c, z) => {
                setMapCenter(c)
                setMapZoom(z)
              }}
              height={420}
            />
          </Paper>
        </Box>
      )}
    </Stack>
  )
}
