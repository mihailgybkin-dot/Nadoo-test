import { StrictMode } from 'react'

import { createRoot } from 'react-dom/client'

import { BrowserRouter, Route, Routes } from 'react-router-dom'

import Landing from './pages/Landing'

import Legal from './pages/Legal'

import LegalDocumentView from './pages/LegalDocumentView'

import './index.css'



createRoot(document.getElementById('root')!).render(

  <StrictMode>

    <BrowserRouter>

      <Routes>

        <Route path="/" element={<Landing />} />

        <Route

          path="/legal"

          element={<Legal basePath="/legal" backTo="/" backLabel="← На главную" />}

        />

        <Route

          path="/legal/:docId"

          element={<LegalDocumentView backTo="/legal" backLabel="← К списку документов" />}

        />

      </Routes>

    </BrowserRouter>

  </StrictMode>,

)

