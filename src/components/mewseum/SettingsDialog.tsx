import { useEffect, useState } from 'react';
import { RiDownloadLine, RiLeafLine, RiLock2Line, RiSparkling2Line } from '@remixicon/react';
import { Button } from '@/components/base/buttons/button';
import { Switch } from '@/components/base/switch/switch';
import { Modal, ModalHeader, ModalBody, ModalFooter } from '@/components/base/modal/modal';
import { FileUpload } from '@/components/base/file-upload/file-upload';
import { toast } from '@/components/base/toast/toast';
import { exportArchive, restoreArchive } from '@/lib/library';
import { downloadBlob, errorMessage, formatBytes } from '@/ui';
import type { usePwa } from '@/pwa';
import type { useLocalIntelligence } from '@/local-ai';
import type { LibrarySnapshot } from '@/types';

interface Props { intelligence: ReturnType<typeof useLocalIntelligence>; library: LibrarySnapshot; pwa: ReturnType<typeof usePwa>; dark: boolean; onDarkChange: (dark: boolean) => void; onClose: () => void; onInstall: () => void; onRestore: () => Promise<void> }
export function SettingsDialog({ intelligence, library, pwa, dark, onDarkChange, onClose, onInstall, onRestore }: Props) {
  const [error, setError] = useState('');
  const [busy, setBusy] = useState('');
  const [restoreOpen, setRestoreOpen] = useState(false);
  const [persistent, setPersistent] = useState<boolean>();
  const [used, setUsed] = useState<number>();
  const [quota, setQuota] = useState<number>();
  const [progress, setProgress] = useState('');
  useEffect(() => {
    navigator.storage?.persisted?.().then(setPersistent).catch(() => {});
    navigator.storage?.estimate?.().then(result => { setUsed(result.usage); setQuota(result.quota); }).catch(() => {});
  }, []);
  async function run(label: string, work: () => Promise<void>) {
    setBusy(label); setError('');
    try { await work(); } catch (cause) { setError(errorMessage(cause)); } finally { setBusy(''); setProgress(''); }
  }
  async function enableAi() {
    await run('Preparing device AI', async () => {
      await intelligence.enable();
      await intelligence.setAutoAnalyze(true);
      await intelligence.enqueue(library.photos.filter(photo => !photo.analysis || photo.analysis.source !== 'device'));
      toast.success('Mimi is ready.', { description: 'Your library will be organized on this device.' });
    });
  }
  const ai = intelligence.status;
  const bytes = library.photos.reduce((sum, photo) => sum + photo.byteSize, 0);
  return <Modal overlayClassName="mobile-sheet" className="mobile-sheet-panel" isOpen onOpenChange={open => { if (!open && !busy) onClose(); }} isDismissable={!busy} size="lg">
    <ModalHeader title="Make yourself at home" description="Your memories. Your choices." showCloseButton={!busy} />
    <ModalBody><div className="settings-content form-stack">
      <section className="settings-section"><div className="settings-title"><RiSparkling2Line size={21} /><h2 className="serif">Mimi’s device AI</h2><span className="status-label">{intelligence.enabled ? 'On this device' : 'Optional'}</span></div><p className="text-body-regular muted">Suggested tags and visual search, processed on your phone. Video suggestions use one preview frame. You stay in charge of captions, cat names, and accepted tags.</p>
        {!intelligence.enabled ? <><p className="text-caption-1-regular muted">Download about 55 MB of model and runtime files, plus app files. Cloudflare only delivers public model files; your photos, frames, captions and searches are never sent for processing.</p><Button leadingIcon={RiDownloadLine} disabled={Boolean(busy)} onClick={enableAi}>Download & organize on this device</Button></> : <><div className="setting-row"><div><p className="text-body-medium">Organize new memories automatically</p><p className="muted text-caption-1-regular">Runs while the app is open. Suggestions never overwrite your choices.</p></div><Switch aria-label="Automatically organize new imports" isSelected={intelligence.autoAnalyze} onChange={value => void run('Saving your preference', () => intelligence.setAutoAnalyze(value))} isDisabled={Boolean(busy)} /></div><div className="inline-actions"><Button variant="secondary" disabled={Boolean(busy)} onClick={() => void run('Queuing your library', async () => { await intelligence.enqueue(library.photos.filter(photo => !photo.analysis || photo.analysis.source !== 'device')); toast.success('Unorganized memories added to Mimi’s queue.'); })}>Organize existing memories</Button><Button variant="secondary" disabled={Boolean(busy)} onClick={() => void run('Pausing device AI', intelligence.disable)}>Pause AI</Button></div></>}
        {(ai.phase === 'loading' || ai.processingId || ai.pending > 0) && <div className="ai-progress" role="status"><p className="text-body-medium">{ai.phase === 'loading' ? 'Downloading & preparing Mimi…' : ai.processingId ? 'Organizing a memory on this device…' : `${ai.pending} memories in the queue`}</p>{ai.progress !== null && <progress max="100" value={ai.progress} aria-label="Device AI download progress" />}<p className="text-caption-1-regular muted">{ai.totalBytes > 0 ? `${formatBytes(ai.downloadedBytes)} of ${formatBytes(ai.totalBytes)}` : 'The first setup can take a little while.'}</p></div>}
        <p className="text-caption-1-regular muted">{ai.indexedCount} memories ready for visual search{ai.backend ? ` · ${ai.backend === 'webgpu' ? 'GPU acceleration' : 'Local CPU processing'}` : ''}. {ai.modelCached ? 'Model files are cached for offline use.' : 'A complete model download is needed before offline AI works.'}</p>
        {ai.error && <div className="error-panel form-stack"><p className="text-body-regular">{ai.error}</p><Button variant="secondary" disabled={Boolean(busy)} onClick={() => void run('Retrying device AI', intelligence.retry)}>Retry</Button></div>}
      </section>
      <section className="settings-section"><div className="settings-title"><RiLeafLine size={21} /><h2 className="serif">Your originals</h2><span className="status-label">{formatBytes(bytes)}</span></div><p className="text-body-regular muted">{library.photos.length} photos and videos kept on this device. Make a ZIP backup before clearing browser data or changing phones.</p><div className="inline-actions"><Button variant="secondary" leadingIcon={RiDownloadLine} disabled={Boolean(busy)} onClick={() => void run('Packing your archive', async () => { const archive = await exportArchive({ onProgress: (done, total) => setProgress(`${done} of ${total} originals`) }); downloadBlob(archive, `Mewseum-backup-${new Date().toISOString().slice(0, 10)}.zip`); toast.success('Your full backup is ready to download.'); })}>Export full backup</Button><Button variant="secondary" disabled={Boolean(busy)} onClick={() => setRestoreOpen(!restoreOpen)}>Restore a backup</Button></div>
        {restoreOpen && <div className="form-stack"><p className="text-caption-1-regular muted">Choose one Mewseum ZIP, up to 512 MB. Originals are checked before restore adds anything. Large archives need extra memory; unsupported video codecs can prevent a restore on this browser.</p><FileUpload allowedExtensions={['zip']} maxBytes={512 * 1024 * 1024} onUpload={async (files, report) => { if (files.length !== 1) throw new Error('Choose one backup at a time.'); setBusy('Restoring your archive'); try { await restoreArchive(files[0], { onProgress: (done, total) => report(done / Math.max(total, 1) * 100) }); await onRestore(); setRestoreOpen(false); toast.success('Your memories are back.'); } finally { setBusy(''); } }} /></div>}
        <div className="setting-row"><div><p className="text-body-medium">Protect device storage</p><p className="text-caption-1-regular muted">{persistent ? 'Browser storage protection is granted. A separate backup is still best.' : 'Ask Chrome to protect your archive from automatic cleanup.'}</p></div><Button variant="secondary" disabled={persistent || Boolean(busy) || !navigator.storage?.persist} onClick={() => void run('Requesting storage protection', async () => { const result = await navigator.storage.persist(); setPersistent(result); toast(result ? 'Storage protection granted.' : 'Chrome hasn’t granted storage protection. Keep a backup.'); })}>{persistent ? 'Protected' : 'Request'}</Button></div>
        {used !== undefined && quota !== undefined && <p className="text-caption-1-regular muted">This app uses approximately {formatBytes(used)} of {formatBytes(quota)} allowed by the browser, including models and cached app files.</p>}
      </section>
      <section className="settings-section"><div className="settings-title"><RiLock2Line size={21} /><h2 className="serif">At home on your phone</h2></div><div className="setting-row"><div><p className="text-body-medium">Evening colors</p><p className="text-caption-1-regular muted">A softer glow for late-night cat appreciation.</p></div><Switch aria-label="Evening colors" isSelected={dark} onChange={onDarkChange} /></div><div className="setting-row"><div><p className="text-body-medium">{pwa.isStandalone ? 'Mewseum is installed' : 'Install Mewseum'}</p><p className="text-caption-1-regular muted">{pwa.offlineReady ? 'The app is ready for offline visits.' : 'Open online once to prepare offline use.'}</p></div><Button variant="secondary" leadingIcon={RiDownloadLine} onClick={onInstall}>{pwa.isStandalone ? 'Installed' : 'Install'}</Button></div><p className="text-caption-1-regular muted">Use Share original to open your phone’s sharing sheet. Camera, sharing and install features depend on your browser. Mimi’s animation respects reduced motion.</p><p className="text-caption-1-regular muted">No account, tracking scripts, or cloud photo storage. Keep a ZIP backup to move your collection to another browser or the future native Android app.</p></section>
      {busy && <p className="text-body-medium" role="status">{busy}… {progress}</p>}{error && <p className="error-panel text-body-regular" role="alert">{error}</p>}
    </div></ModalBody><ModalFooter><Button variant="secondary" disabled={Boolean(busy)} onClick={onClose}>Done</Button></ModalFooter>
  </Modal>;
}
