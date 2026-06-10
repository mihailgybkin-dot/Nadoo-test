import { useParams } from 'react-router-dom'
import CreateRental from './CreateRental'

export default function EditRental() {
  const { id } = useParams<{ id: string }>()
  return <CreateRental editId={id ?? null} />
}

