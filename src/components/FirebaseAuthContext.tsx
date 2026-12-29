import React, { Component, createContext, ReactNode, useContext, useEffect, useState } from 'react';
import { onAuthStateChanged, User } from 'firebase/auth';
import { auth, signInWithGoogle, signOutUser } from '../lib/firebase';

interface FirebaseAuthContextValue {
  user: User | null;
  authReady: boolean;
  authLoading: boolean;
  authError: string | null;
  signIn: () => Promise<User | null>;
  signOut: () => Promise<void>;
}

const FirebaseAuthContext = createContext<FirebaseAuthContextValue>({
  user: null,
  authReady: false,
  authLoading: false,
  authError: null,
  signIn: async () => null,
  signOut: async () => {},
});

export function FirebaseProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [authReady, setAuthReady] = useState(false);
  const [authLoading, setAuthLoading] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);

  useEffect(() => {
    const unsub = onAuthStateChanged(auth, (nextUser) => {
      setUser(nextUser);
      setAuthReady(true);
    });
    return unsub;
  }, []);

  async function signIn(): Promise<User | null> {
    setAuthError(null);
    setAuthLoading(true);
    try {
      const cred = await signInWithGoogle();
      setUser(cred.user);
      return cred.user;
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      if (!msg.includes('popup-closed-by-user')) {
        setAuthError('No se pudo iniciar sesión con Google. Permití las ventanas emergentes e intentá nuevamente.');
      }
      return null;
    } finally {
      setAuthLoading(false);
    }
  }

  async function signOut() {
    setAuthError(null);
    await signOutUser();
    setUser(null);
  }

  return (
    <FirebaseAuthContext.Provider value={{ user, authReady, authLoading, authError, signIn, signOut }}>
      {children}
    </FirebaseAuthContext.Provider>
  );
}

export function useFirebaseAuth() {
  return useContext(FirebaseAuthContext);
}

interface ErrorBoundaryState {
  hasError: boolean;
  message: string;
}

export class FirebaseErrorBoundary extends Component<{ children: ReactNode }, ErrorBoundaryState> {
  state: ErrorBoundaryState = { hasError: false, message: '' };

  static getDerivedStateFromError(error: Error): ErrorBoundaryState {
    return { hasError: true, message: error.message || 'Ocurrió un error inesperado.' };
  }

  componentDidCatch(error: Error) {
    console.error('FirebaseErrorBoundary caught:', error);
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="flex min-h-screen flex-col items-center justify-center bg-black px-6 text-center text-white">
          <h1 className="font-display text-2xl font-bold text-[#FFD738]">Error de sincronización</h1>
          <p className="mt-2 max-w-md text-xs text-[#9CA3AF]">
            Hubo un problema al comunicarse con la nube. Recargá la pantalla para volver a conectar.
          </p>
          <button
            onClick={() => window.location.reload()}
            className="mt-5 rounded-xl bg-[#FFD738] px-5 py-2.5 text-sm font-bold text-black"
          >
            Recargar
          </button>
        </div>
      );
    }
    return this.props.children;
  }
}
