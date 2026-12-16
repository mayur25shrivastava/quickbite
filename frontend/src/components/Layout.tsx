import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useCart } from '../cart/CartContext';
import ChatWidget from './ai/ChatWidget';

const linkClass = ({ isActive }: { isActive: boolean }) =>
  `px-2 py-1 rounded ${isActive ? 'bg-orange-100 text-orange-700' : 'text-stone-600 hover:text-stone-900'}`;

export default function Layout() {
  const { user, signOut } = useAuth();
  const { count } = useCart();
  const navigate = useNavigate();

  return (
    <div className="min-h-screen">
      <header className="border-b border-stone-200 bg-white">
        <nav className="mx-auto flex max-w-4xl items-center gap-3 px-4 py-3" aria-label="Main">
          <Link to="/" className="mr-4 text-lg font-bold text-orange-600">
            QuickBite
          </Link>
          <NavLink to="/" end className={linkClass}>
            Restaurants
          </NavLink>
          {user && (
            <>
              <NavLink to="/orders" className={linkClass}>
                Orders
              </NavLink>
              <NavLink to="/notifications" className={linkClass}>
                Notifications
              </NavLink>
              <NavLink to="/support" className={linkClass}>
                Support
              </NavLink>
            </>
          )}
          <div className="ml-auto flex items-center gap-3">
            <NavLink to="/cart" className={linkClass}>
              Cart{count > 0 ? ` (${count})` : ''}
            </NavLink>
            {user ? (
              <>
                <span className="hidden text-sm text-stone-500 sm:inline">{user.email}</span>
                <button
                  type="button"
                  className="rounded border border-stone-300 px-3 py-1 text-sm hover:bg-stone-100"
                  onClick={() => {
                    signOut();
                    navigate('/');
                  }}
                >
                  Sign out
                </button>
              </>
            ) : (
              <NavLink to="/login" className={linkClass}>
                Sign in
              </NavLink>
            )}
          </div>
        </nav>
      </header>
      <main className="mx-auto max-w-4xl px-4 py-6">
        <Outlet />
      </main>
      {user && <ChatWidget />}
    </div>
  );
}
