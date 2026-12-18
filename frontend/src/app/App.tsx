import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { getApiBaseUrl } from '../config/apiConfig';
import { AuthProvider } from './AuthContext';
import { StoreProvider } from './StoreContext';
import { ThemeProvider } from './ThemeContext';
import { ProtectedRoute } from '../components/ProtectedRoute';
import { ActivityAnalyticsPage } from '../features/activity/ActivityAnalyticsPage';
import { ApprovalCenterPage } from '../features/approvals/ApprovalCenterPage';
import { LoginPage } from '../features/auth/LoginPage';
import { RegisterPage } from '../features/auth/RegisterPage';
import { HomeDashboardPage } from '../features/dashboard/HomeDashboardPage';
import { InventoryPage } from '../features/inventory/InventoryPage';
import { PurchaseOrdersPage } from '../features/purchaseOrders/PurchaseOrdersPage';
import { SalesPage } from '../features/sales/SalesPage';
import { StoreSetupPage } from '../features/store/StoreSetupPage';
import { UdhaarLedgerPage } from '../features/udhaar/UdhaarLedgerPage';
import { ProductClarificationPage } from '../features/voice/ProductClarificationPage';
import { TransactionConfirmationPage } from '../features/voice/TransactionConfirmationPage';
import { VoiceAssistantPage } from '../features/voice/VoiceAssistantPage';

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/register" element={<RegisterPage />} />
      <Route element={<ProtectedRoute />}>
        <Route path="/" element={<HomeDashboardPage />} />
        <Route path="/setup" element={<StoreSetupPage />} />
        <Route path="/voice" element={<VoiceAssistantPage />} />
        <Route path="/voice/clarify" element={<ProductClarificationPage />} />
        <Route path="/voice/confirm" element={<TransactionConfirmationPage />} />
        <Route path="/inventory" element={<InventoryPage />} />
        <Route path="/sales" element={<SalesPage />} />
        <Route path="/udhaar" element={<UdhaarLedgerPage />} />
        <Route path="/purchase-orders" element={<PurchaseOrdersPage />} />
        <Route path="/approvals" element={<ApprovalCenterPage />} />
        <Route path="/activity" element={<ActivityAnalyticsPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

export function App() {
  try {
    getApiBaseUrl();
  } catch (err) {
    const message = err instanceof Error ? err.message : 'Invalid API base URL configuration.';
    return (
      <div className="min-h-screen bg-light-surface text-light-on-surface flex items-center justify-center p-6">
        <div role="alert" className="max-w-md rounded-lg bg-light-error-container text-light-on-error-container p-5">
          <h1 className="font-title text-title-md mb-2">Configuration Error</h1>
          <p className="font-body text-body-md">{message}</p>
        </div>
      </div>
    );
  }

  return (
    <ThemeProvider>
      <AuthProvider>
        <StoreProvider>
          <BrowserRouter>
            <AppRoutes />
          </BrowserRouter>
        </StoreProvider>
      </AuthProvider>
    </ThemeProvider>
  );
}
