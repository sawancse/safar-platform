import { Routes, Route, Navigate } from 'react-router-dom';
import AdminLayout from './components/AdminLayout';
import LoginPage from './pages/LoginPage';
import DashboardPage from './pages/DashboardPage';
import ListingsPage from './pages/ListingsPage';
import HostsPage from './pages/HostsPage';
import HostDetailPage from './pages/HostDetailPage';
import KycPage from './pages/KycPage';
import RefundsPage from './pages/RefundsPage';
import RevenuePage from './pages/RevenuePage';
import PayoutsPage from './pages/PayoutsPage';
import BookingsPage from './pages/BookingsPage';
import GuestsPage from './pages/GuestsPage';
import ChannelManagerPage from './pages/ChannelManagerPage';
import SalePropertiesPage from './pages/SalePropertiesPage';
import RoomOccupancyPage from './pages/RoomOccupancyPage';
import CooksPage from './pages/CooksPage';
import StaffPoolPage from './pages/StaffPoolPage';
import EventPricingPage from './pages/EventPricingPage';
import PartnerVendorsPage from './pages/PartnerVendorsPage';
import ServiceListingsPage from './pages/ServiceListingsPage';
import CommissionRatesPage from './pages/CommissionRatesPage';
import FixedPricesPage from './pages/FixedPricesPage';
import HotelSupplyPage from './pages/HotelSupplyPage';
import VendorInvitesPage from './pages/VendorInvitesPage';
import VendorLeadsPage from './pages/VendorLeadsPage';
import EnquiriesPage from './pages/EnquiriesPage';
import DamageClaimsPage from './pages/DamageClaimsPage';
import VendorRewardsPage from './pages/VendorRewardsPage';
import InsuranceLeadsPage from './pages/InsuranceLeadsPage';
import CouponsPage from './pages/CouponsPage';
import SuppliersPage from './pages/SuppliersPage';
import PurchaseOrdersPage from './pages/PurchaseOrdersPage';
import StockPage from './pages/StockPage';
import DonorsPage from './pages/DonorsPage';
import ExperiencesPage from './pages/ExperiencesPage';
import AgreementsPage from './pages/AgreementsPage';
import HomeLoanPage from './pages/HomeLoanPage';
import LegalCasesPage from './pages/LegalCasesPage';
import InteriorsPage from './pages/InteriorsPage';
import BuilderProjectsPage from './pages/BuilderProjectsPage';
import ProfessionalsPage from './pages/ProfessionalsPage';
import PgManagementPage from './pages/PgManagementPage';
import UsersPage from './pages/UsersPage';

function ProtectedRoute({ children }: { children: React.ReactNode }) {
  const token = localStorage.getItem('admin_token');
  if (!token) return <Navigate to="/login" replace />;
  return <>{children}</>;
}

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route
        path="/"
        element={
          <ProtectedRoute>
            <AdminLayout />
          </ProtectedRoute>
        }
      >
        <Route index element={<Navigate to="/dashboard" replace />} />
        <Route path="dashboard" element={<DashboardPage />} />
        <Route path="bookings" element={<BookingsPage />} />
        <Route path="listings" element={<ListingsPage />} />
        <Route path="hosts" element={<HostsPage />} />
        <Route path="hosts/:hostId" element={<HostDetailPage />} />
        <Route path="guests" element={<GuestsPage />} />
        <Route path="kyc" element={<KycPage />} />
        <Route path="revenue" element={<RevenuePage />} />
        <Route path="refunds" element={<RefundsPage />} />
        <Route path="payouts" element={<PayoutsPage />} />
        <Route path="channel-manager" element={<ChannelManagerPage />} />
        <Route path="sale-properties" element={<SalePropertiesPage />} />
        <Route path="builder-projects" element={<BuilderProjectsPage />} />
        <Route path="room-occupancy" element={<RoomOccupancyPage />} />
        <Route path="service-bookings" element={<CooksPage key="bookings" section="bookings" />} />
        <Route path="cooks" element={<CooksPage key="cooks" section="cooks" />} />
        <Route path="staff-pool" element={<StaffPoolPage />} />
        <Route path="event-pricing" element={<EventPricingPage />} />
        <Route path="vendors" element={<PartnerVendorsPage />} />
        <Route path="service-listings" element={<ServiceListingsPage />} />
        <Route path="commission-rates" element={<CommissionRatesPage />} />
        <Route path="fixed-prices" element={<FixedPricesPage />} />
        <Route path="hotel-supply" element={<HotelSupplyPage />} />
        <Route path="vendor-invites" element={<VendorInvitesPage />} />
        <Route path="enquiries" element={<EnquiriesPage />} />
        <Route path="damage-claims" element={<DamageClaimsPage />} />
        <Route path="vendor-rewards" element={<VendorRewardsPage />} />
        <Route path="vendor-leads" element={<VendorLeadsPage />} />
        <Route path="insurance-leads" element={<InsuranceLeadsPage />} />
        <Route path="coupons" element={<CouponsPage />} />
        <Route path="suppliers" element={<SuppliersPage />} />
        <Route path="purchase-orders" element={<PurchaseOrdersPage />} />
        <Route path="stock" element={<StockPage />} />
        <Route path="donors" element={<DonorsPage />} />
        <Route path="experiences" element={<ExperiencesPage />} />
        <Route path="agreements" element={<AgreementsPage />} />
        <Route path="home-loans" element={<HomeLoanPage />} />
        <Route path="legal-cases" element={<LegalCasesPage />} />
        <Route path="interiors" element={<InteriorsPage />} />
        <Route path="professionals" element={<ProfessionalsPage />} />
        <Route path="pg-management" element={<PgManagementPage />} />
        <Route path="users" element={<UsersPage />} />
      </Route>
    </Routes>
  );
}
