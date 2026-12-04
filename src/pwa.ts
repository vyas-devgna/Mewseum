import { useCallback, useEffect, useState } from 'react';
import { useRegisterSW } from 'virtual:pwa-register/react';

type InstallOutcome = 'accepted' | 'dismissed' | 'unavailable';
type InstallPromptEvent = Event & {
  prompt(): Promise<void>;
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed'; platform: string }>;
};

function standalone(): boolean {
  return typeof window !== 'undefined' && (
    window.matchMedia('(display-mode: standalone)').matches ||
    Boolean((navigator as Navigator & { standalone?: boolean }).standalone)
  );
}

function appleMobile(): boolean {
  if (typeof navigator === 'undefined') return false;
  return /iPhone|iPad|iPod/.test(navigator.userAgent) ||
    (/Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1);
}

/** Mount once near the app root. Updates require a deliberate click before reloading. */
export function usePwa() {
  const [installPrompt, setInstallPrompt] = useState<InstallPromptEvent | null>(null);
  const [isStandalone, setStandalone] = useState(standalone);
  const [isIOS] = useState(appleMobile);
  const [registrationError, setRegistrationError] = useState<string | null>(null);
  const {
    offlineReady: [offlineReady, setOfflineReady],
    needRefresh: [updateAvailable, setUpdateAvailable],
    updateServiceWorker,
  } = useRegisterSW({
    immediate: true,
    onRegisterError(error: unknown) {
      setRegistrationError(error instanceof Error ? error.message : 'Offline setup could not finish.');
    },
  });

  useEffect(() => {
    const displayMode = window.matchMedia('(display-mode: standalone)');
    const capturePrompt = (event: Event) => {
      event.preventDefault();
      setInstallPrompt(event as InstallPromptEvent);
    };
    const installed = () => {
      setInstallPrompt(null);
      setStandalone(true);
    };
    const updateDisplayMode = () => setStandalone(standalone());
    window.addEventListener('beforeinstallprompt', capturePrompt);
    window.addEventListener('appinstalled', installed);
    displayMode.addEventListener('change', updateDisplayMode);
    return () => {
      window.removeEventListener('beforeinstallprompt', capturePrompt);
      window.removeEventListener('appinstalled', installed);
      displayMode.removeEventListener('change', updateDisplayMode);
    };
  }, []);

  const install = useCallback(async (): Promise<InstallOutcome> => {
    if (!installPrompt) return 'unavailable';
    // A beforeinstallprompt event is single-use, including when the user dismisses it.
    setInstallPrompt(null);
    try {
      await installPrompt.prompt();
      return (await installPrompt.userChoice).outcome;
    } catch {
      return 'unavailable';
    }
  }, [installPrompt]);

  const applyUpdate = useCallback(async () => {
    // The caller should disable its update button while saving/importing a file.
    await updateServiceWorker(true);
  }, [updateServiceWorker]);

  return {
    canInstall: Boolean(installPrompt) && !isStandalone,
    isStandalone,
    isIOS,
    requiresManualInstall: !isStandalone && !installPrompt,
    install,
    requestInstall: install,
    updateAvailable,
    applyUpdate,
    dismissUpdate: () => setUpdateAvailable(false),
    offlineReady,
    dismissOfflineReady: () => setOfflineReady(false),
    registrationError,
  };
}
