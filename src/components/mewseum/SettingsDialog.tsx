import { useEffect, useState } from 'react';
import { RiCloudLine, RiDownloadLine, RiKey2Line, RiLeafLine, RiRefreshLine, RiShieldCheckLine } from '@remixicon/react';
import { Button } from '@/components/base/buttons/button';
import { Input } from '@/components/base/input/input';
import { Switch } from '@/components/base/switch/switch';
import { Modal, ModalHeader, ModalBody, ModalFooter } from '@/components/base/modal/modal';
import { FileUpload } from '@/components/base/file-upload/file-upload';
import { toast } from '@/components/base/toast/toast';
import { exportArchive, restoreArchive } from '@/lib/library';
import { createVault, deleteVault, getCapabilities, getCloudMetadata, getVault, recoverVault, syncMetadata, type CloudCapabilities, type CloudVault } from '@/cloud';
import { downloadBlob, errorMessage, formatBytes } from '@/ui';
import type { Automation } from '@/automation';
import type { usePwa } from '@/pwa';
import type { LibrarySnapshot } from '@/types';

interface Props { automation: Automation; library: LibrarySnapshot; pwa: ReturnType<typeof usePwa>; dark: boolean; onDarkChange: (dark: boolean) => void; onClose: () => void; onInstall: () => void; onRestore: () => Promise<void> }
export function SettingsDialog({ automation, library, pwa, dark, onDarkChange, onClose, onInstall, onRestore }: Props) {
  const [vault, setVault] = useState<CloudVault>();
  const [capabilities, setCapabilities] = useState<CloudCapabilities>();
  const [cloudError, setCloudError] = useState('');
  const [actionError, setActionError] = useState('');
  const [busy, setBusy] = useState('');
  const [restoreOpen, setRestoreOpen] = useState(false);
  const [recoveryOpen, setRecoveryOpen] = useState(false);
  const [recoveryKey, setRecoveryKey] = useState('');
  const [deleteConfirm, setDeleteConfirm] = useState(false);
  const [persistent, setPersistent] = useState<boolean | undefined>();
  const [progress, setProgress] = useState('');
  const [consent, setConsent] = useState(false);
  const [cloudWriteConfirm, setCloudWriteConfirm] = useState(false);
  useEffect(() => {
    let active = true;
    getVault().then(result => { if (active) setVault(result); }).catch(error => { if (active) setActionError(errorMessage(error)); });
    getCapabilities().then(result => { if (active) setCapabilities(result); }).catch(error => { if (active) setCloudError(errorMessage(error)); });
    navigator.storage?.persisted?.().then(value => { if (active) setPersistent(value); }).catch(() => {});
    return () => { active = false; };
  }, []);
  async function run(label: string, work: () => Promise<void>) {
    setBusy(label); setActionError('');
    try { await work(); } catch (error) { setActionError(errorMessage(error)); } finally { setBusy(''); setProgress(''); }
  }
  async function saveArchive() {
    await run('Exporting your archive', async () => {
      const blob = await exportArchive({ onProgress: (done, total) => setProgress(`${done} of ${total} originals packed`) });
      downloadBlob(blob, `Mewseum-backup-${new Date().toISOString().slice(0, 10)}.zip`);
      toast.success('Your archive is ready to download.', { description: 'Keep the ZIP somewhere separate from this browser.' });
    });
  }
  async function connect() {
    await run('Creating your private vault', async () => { setVault(await createVault()); toast.success('Your private vault is ready.', { description: 'Download your recovery key and then choose what to sync.' }); });
  }
  async function sync() {
    await run('Syncing library details', async () => { await syncMetadata(library); setVault(await getVault()); setCloudWriteConfirm(false); toast.success('Your library details are synced.', { description: 'Photo originals remain on this device. Export a ZIP for a full backup.' }); });
  }
  async function restore(files: File[], update: (percent: number) => void) {
    if (files.length !== 1) throw new Error('Choose one Mewseum ZIP backup at a time.');
    setBusy('Restoring your archive'); setActionError('');
    try {
      const result = await restoreArchive(files[0], { onProgress: (done, total) => update(done / Math.max(1, total) * 100) });
      await onRestore(); setRestoreOpen(false);
      toast.success('Your backup has been restored.', { description: 'Originals were checked before anything was added. Existing pictures stay intact.' });
      void result;
    } finally { setBusy(''); }
  }
  const bytes = library.photos.reduce((sum, photo) => sum + photo.byteSize, 0);
  return <Modal overlayClassName="mobile-sheet" className="mobile-sheet-panel" isOpen onOpenChange={open => { if (!open && !busy) onClose(); }} isDismissable={!busy} size="lg">
    <ModalHeader title="Your little settings." description="A comfortable home, with you in control." showCloseButton={!busy} />
    <ModalBody><div className="settings-content form-stack">
      <section className="settings-section"><div className="settings-title"><RiLeafLine size={21} /><h2 className="serif text-title-2-medium">Safe on this device</h2><span className="status-label">{formatBytes(bytes)}</span></div><p className="text-body-regular muted">{library.photos.length} original pictures, plus your cats, captions, and collections. Browser storage can be cleared, so a separate ZIP backup matters.</p><div className="inline-actions"><Button variant="secondary" leadingIcon={RiDownloadLine} onClick={saveArchive} disabled={Boolean(busy)}>Export full backup</Button><Button variant="secondary" disabled={Boolean(busy)} onClick={() => setRestoreOpen(!restoreOpen)}>Restore a backup</Button></div>{restoreOpen && <div className="form-stack"><p className="text-caption-1-regular muted">Choose a Mewseum ZIP up to 512 MB. Restore adds missing originals and keeps existing photo edits. Cloud keys are never included in these backups.</p><FileUpload onUpload={restore} allowedExtensions={['zip']} maxBytes={512 * 1024 * 1024} /></div>}<div className="setting-row"><div><p className="text-body-medium">Persistent device storage</p><p className="muted text-caption-1-regular">{persistent ? 'This browser has granted storage protection. A separate backup is still best.' : 'Ask your browser to protect this archive from automatic storage cleanup.'}</p></div><Button variant="secondary" disabled={Boolean(busy) || persistent || !navigator.storage?.persist} onClick={() => void run('Requesting storage protection', async () => { const allowed = await navigator.storage.persist(); setPersistent(allowed); toast(allowed ? 'Storage protection granted.' : 'Your browser has not granted persistent storage. Keep a ZIP backup.'); })}>{persistent ? 'Protected' : 'Request'}</Button></div></section>

      <section className="settings-section"><div className="settings-title"><RiCloudLine size={21} /><h2 className="serif text-title-2-medium">A little cloud support</h2><span className="status-label">{vault ? 'Connected' : 'Optional'}</span></div><p className="text-body-regular muted">Sync names, captions, tags and collections to your private vault. Analyze a photo only when you ask. Your recovery key controls access; anyone with it can access or delete your cloud data.</p><div className="capability-list text-caption-1-regular"><span><span className={capabilities?.metadataSync ? 'status-dot' : 'status-dot neutral'} />Library details {capabilities?.metadataSync ? 'available' : cloudError ? 'unreachable' : 'checking…'}</span><span><span className={capabilities?.imageAnalysis ? 'status-dot' : 'status-dot neutral'} />Photo suggestions {capabilities?.imageAnalysis ? 'available' : cloudError ? 'unreachable' : 'checking…'}</span><span><span className="status-dot neutral" />Original photo backup unavailable</span></div><p className="text-caption-1-regular muted">Original cloud backup awaits storage activation. This version keeps photo files on your device. Cloud analysis processes a smaller preview and is not end-to-end encrypted.</p>{cloudError && <p className="error-text text-caption-1-regular">Cloud connection: {cloudError}</p>}
      {!vault ? <><Switch isSelected={consent} onChange={setConsent}>Create a private vault for optional cloud features</Switch><div className="inline-actions"><Button leadingIcon={RiCloudLine} disabled={!consent || Boolean(busy)} onClick={connect}>Create my vault</Button><Button variant="secondary" disabled={Boolean(busy)} onClick={() => setRecoveryOpen(!recoveryOpen)}>I have a recovery key</Button></div>{recoveryOpen && <form className="form-stack" onSubmit={event => { event.preventDefault(); void run('Connecting your existing vault', async () => { setVault(await recoverVault(recoveryKey)); setRecoveryKey(''); setRecoveryOpen(false); toast.success('Your vault is connected.', { description: 'Remote details are available to download. Your local library was not replaced.' }); }); }}><Input label="Recovery key" type="password" value={recoveryKey} onChange={setRecoveryKey} isRequired autoComplete="off" /><p className="muted text-caption-1-regular">Connecting does not restore photo originals or merge library details. You can download the cloud metadata below; restore originals from your ZIP backup.</p><Button type="submit" disabled={Boolean(busy) || !recoveryKey.trim()}>Connect existing vault</Button></form>}</> : <><div className="inline-actions"><Button leadingIcon={RiRefreshLine} disabled={Boolean(busy)} onClick={() => setCloudWriteConfirm(!cloudWriteConfirm)}>Sync library details</Button><Button variant="secondary" leadingIcon={RiKey2Line} disabled={Boolean(busy)} onClick={() => { downloadBlob(new Blob([`Mewseum private vault recovery key\n\n${vault.recoveryKey}\n\nKeep this file private. Anyone with this key can read or delete your cloud library.\nPhoto originals are not included in the cloud metadata.\n`], { type: 'text/plain' }), 'Mewseum-private-recovery-key.txt'); toast.success('Recovery key ready to download. Keep it private.'); }}>Save recovery key</Button></div><p className="text-caption-1-regular muted">{vault.lastSyncedAt ? `Last synced ${new Date(vault.lastSyncedAt).toLocaleString()}. Changes after this time stay local until you sync again.` : 'No metadata has been synced from this device yet.'}</p>{cloudWriteConfirm && <div className="confirmation-box form-stack"><p className="text-body-regular">Replace the cloud metadata snapshot with this device’s {library.photos.length} photos, {library.cats.length} cats and {library.collections.length} collections? Originals won’t be uploaded. If another device has newer changes, the sync will stop for review.</p><div className="inline-actions"><Button disabled={Boolean(busy)} onClick={sync}>Sync this library</Button><Button variant="secondary" disabled={Boolean(busy)} onClick={() => setCloudWriteConfirm(false)}>Cancel</Button></div></div>}<div className="inline-actions"><Button variant="secondary" disabled={Boolean(busy)} onClick={() => void run('Downloading cloud details', async () => { const snapshot = await getCloudMetadata(); downloadBlob(new Blob([JSON.stringify(snapshot, null, 2)], { type: 'application/json' }), 'Mewseum-cloud-metadata.json'); toast.success('Cloud details ready to download.', { description: 'This JSON contains library details, not photo files.' }); })}>Download cloud details</Button><Button variant="secondary" className="text-link" disabled={Boolean(busy)} onClick={() => setDeleteConfirm(!deleteConfirm)}>Delete cloud vault</Button></div>{deleteConfirm && <div className="confirmation-box form-stack"><p className="text-body-regular">Permanently delete this vault’s cloud details and analysis cache? Your local pictures and collections stay here. The recovery key will stop working.</p><div className="inline-actions"><Button variant="danger" disabled={Boolean(busy)} onClick={() => void run('Deleting cloud vault', async () => { await deleteVault(); setVault(undefined); setDeleteConfirm(false); setConsent(false); toast.success('The cloud vault has been deleted. Local photos are still here.'); })}>Delete cloud vault</Button><Button variant="secondary" disabled={Boolean(busy)} onClick={() => setDeleteConfirm(false)}>Keep it</Button></div></div>}</>}
      </section>

      <section className="settings-section"><div className="settings-title"><RiShieldCheckLine size={21} /><h2 className="serif text-title-2-medium">Make yourself at home</h2></div><div className="setting-row"><div><p className="text-body-medium">Evening at the Mewseum</p><p className="muted text-caption-1-regular">A quieter palette for late-night cat appreciation.</p></div><Switch aria-label="Evening colors" isSelected={dark} onChange={onDarkChange} /></div><div className="setting-row"><div><p className="text-body-medium">{pwa.isStandalone ? 'Mewseum is installed' : 'Install the little app'}</p><p className="muted text-caption-1-regular">{pwa.offlineReady ? 'The app is ready for offline visits.' : 'Open online once to prepare the app for offline use.'}</p></div><Button variant="secondary" leadingIcon={RiDownloadLine} onClick={onInstall}>{pwa.isStandalone ? 'Installed' : 'Install'}</Button></div><p className="text-caption-1-regular muted">The animated curator follows your device’s reduced-motion preference. Generated sample artwork stays separate from your own archive.</p></section>
      {busy && <p role="status" className="text-body-medium">{busy}… {progress}</p>}{actionError && <div role="alert" className="error-panel text-body-regular">{actionError}</div>}
    </div></ModalBody><ModalFooter><Button variant="secondary" disabled={Boolean(busy)} onClick={onClose}>All cozy. Done.</Button></ModalFooter>
  </Modal>;
}
