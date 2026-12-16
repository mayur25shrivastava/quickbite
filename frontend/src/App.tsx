import { Link, Route, Routes } from 'react-router-dom';
import Layout from './components/Layout';
import RequireAuth from './components/RequireAuth';
import AuthPage from './pages/AuthPage';
import CartPage from './pages/CartPage';
import MenuPage from './pages/MenuPage';
import NotificationsPage from './pages/NotificationsPage';
import OrderPage from './pages/OrderPage';
import OrdersPage from './pages/OrdersPage';
import RestaurantsPage from './pages/RestaurantsPage';
import SupportPage from './pages/SupportPage';

export default function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route index element={<RestaurantsPage />} />
        <Route path="restaurants/:id" element={<MenuPage />} />
        <Route path="cart" element={<CartPage />} />
        <Route path="login" element={<AuthPage mode="login" />} />
        <Route path="register" element={<AuthPage mode="register" />} />
        <Route element={<RequireAuth />}>
          <Route path="orders" element={<OrdersPage />} />
          <Route path="orders/:id" element={<OrderPage />} />
          <Route path="notifications" element={<NotificationsPage />} />
          <Route path="support" element={<SupportPage />} />
        </Route>
        <Route
          path="*"
          element={
            <p>
              Page not found.{' '}
              <Link to="/" className="text-orange-700 underline">
                Back to the restaurants
              </Link>
            </p>
          }
        />
      </Route>
    </Routes>
  );
}
