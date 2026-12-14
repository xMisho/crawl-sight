import { BrowserRouter, Route, Routes } from 'react-router-dom';
import { StatusPage } from './features/status/StatusPage';

export default function App() {
  return (
    <BrowserRouter basename="/dashboard">
      <Routes>
        <Route path="/" element={<StatusPage />} />
        <Route path="*" element={<main className="mx-auto max-w-xl p-8">
          <h1 className="text-2xl font-semibold">Dashboard page unavailable</h1>
          <a className="mt-4 inline-block text-[#2dd4bf] underline" href="/dashboard/">Connection status</a>
        </main>} />
      </Routes>
    </BrowserRouter>
  );
}
