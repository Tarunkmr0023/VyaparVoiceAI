import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from '../app/AuthContext';
import { LoadingCard } from './StateBanner';

export function ProtectedRoute() {
  const { initializing, isAuthenticated } = useAuth();
  const location = useLocation();

  if (initializing) {
    return (
      <div className="min-h-screen bg-light-surface text-light-on-surface flex items-center justify-center px-4">
        <div className="w-full max-w-md">
          <LoadingCard message="Restoring store session..." />
        </div>
      </div>
    );
  }

  if (!isAuthenticated) {
    const requestedRoute = `${location.pathname}${location.search}${location.hash}`;
    return <Navigate to="/login" replace state={{ from: requestedRoute }} />;
  }

  return <Outlet />;
}
