import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import {
  RiAddLine,
  RiCheckLine,
  RiCloseLine,
  RiDeleteBinLine,
  RiDownload2Line,
  RiHeartFill,
  RiHeartLine,
  RiLink,
  RiMagicLine,
  RiShareLine,
} from '@remixicon/react';
import { Button } from '@/components/base/buttons/button';
import { Input } from '@/components/base/input/input';
import { AlertDialog, Modal, ModalBody, ModalFooter, ModalHeader } from '@/components/base/modal/modal';
import { Textarea } from '@/components/base/textarea/textarea';
import { toast } from '@/components/base/toast/toast';
import {
  acceptSuggestedTag,
  deletePhoto,
  friendlyStorageError,
  rejectSuggestedTag,
  updatePhoto,
  type PhotoPatch,
} from '@/lib/library';
import { normalizeTag } from '@/lib/search';
import type { CatProfile, PhotoRecord } from '@/types';
import { cx } from '@/utils/cx';

export interface PhotoDialogProps {
  photo: PhotoRecord | null;
  cats: CatProfile[];
  onClose: () => void;
  onAnalyze: (photo: PhotoRecord) => void;
  analyzing: boolean;
}

type Draft = { caption: string; tags: string; sourceUrl: string; catIds: string[] };
type Operation = 'save' | 'favorite' | 'suggestion' | 'delete';

function formatDate(value: string): string {
  const date = new Date(value);
  return Number.isNaN(date.valueOf())
    ? 'Unknown'
    : new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' }).format(date);
}

function formatSize(bytes: number): string {
  const value = bytes >= 1_000_000 ? bytes / 1_000_000 : bytes / 1_000;
  return `${new Intl.NumberFormat(undefined, { maximumFractionDigits: 1 }).format(value)} ${bytes >= 1_000_000 ? 'MB' : 'KB'}`;
}

function formatDuration(duration: number): string {
  const seconds = Math.ceil(duration);
  const minutes = Math.floor(seconds / 60);
  return minutes >= 60
    ? `${Math.floor(minutes / 60)}:${String(minutes % 60).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`
    : `${minutes}:${String(seconds % 60).padStart(2, '0')}`;
}

/** The keyed editor keeps drafts stable while the library refreshes around it. */
export function PhotoDialog(props: PhotoDialogProps) {
  return props.photo ? <PhotoEditor key={props.photo.id} {...props} photo={props.photo} /> : null;
}

function PhotoEditor({ photo, cats, onClose, onAnalyze, analyzing }: PhotoDialogProps & { photo: PhotoRecord }) {
  const formId = useId();
  const isVideo = photo.mediaType === 'video' || photo.mimeType.startsWith('video/');
  const [record, setRecord] = useState(photo);
  const [draft, setDraft] = useState<Draft>(() => ({
    caption: photo.caption,
    tags: photo.tags.join(', '),
    sourceUrl: photo.sourceUrl ?? '',
    catIds: [...photo.catIds],
  }));
  const [edited, setEdited] = useState<Partial<Record<keyof Draft, boolean>>>({});
  const [busy, setBusy] = useState<Operation | null>(null);
  const operationPending = useRef(false);
  const [error, setError] = useState('');
  const [confirmDelete, setConfirmDelete] = useState(false);
  async function shareOriginal() {
    const file = new File([record.original], record.fileName, { type: record.mimeType });
    if (!navigator.share || !navigator.canShare?.({ files: [file] })) { toast.info('File sharing is not available in this browser. Use Download to keep the original.'); return; }
    try { await navigator.share({ files: [file], title: record.caption || record.fileName }); }
    catch (error) { if (!(error instanceof DOMException && error.name === 'AbortError')) toast.error('Could not share this file. Try downloading the original.'); }
  }

  // Originals are immutable. Keep the URL stable through metadata refreshes;
  // use the original GIF so an animated picture still moves in its detail view.
  const [displayBlob] = useState(() => photo.mimeType === 'image/gif' ? photo.original : photo.preview);
  const [previewUrl, setPreviewUrl] = useState('');
  const [originalBlob] = useState(photo.original);
  const [videoUrl, setVideoUrl] = useState('');
  const videoElement = useRef<HTMLVideoElement>(null);
  const [playbackError, setPlaybackError] = useState(false);

  useEffect(() => {
    const url = URL.createObjectURL(displayBlob);
    setPreviewUrl(url);
    return () => URL.revokeObjectURL(url);
  }, [displayBlob]);

  useEffect(() => {
    if (!isVideo) return;
    const url = URL.createObjectURL(originalBlob);
    setVideoUrl(url);
    return () => URL.revokeObjectURL(url);
  }, [isVideo, originalBlob]);

  useEffect(() => {
    const element = videoElement.current;
    return () => {
      element?.pause();
      element?.removeAttribute('src');
      element?.load();
    };
  }, [videoUrl]);

  useEffect(() => {
    setRecord((current) => photo.updatedAt >= current.updatedAt ? photo : current);
    // Deliberately leave the editor draft alone: favorites, analysis and other
    // library changes must not replace a caption while someone is typing.
  }, [photo]);

  function edit<K extends keyof Draft>(field: K, value: Draft[K]) {
    setDraft((current) => ({ ...current, [field]: value }));
    setEdited((current) => ({ ...current, [field]: true }));
  }

  async function perform(operation: Operation, action: () => Promise<void>): Promise<boolean> {
    if (operationPending.current) return false;
    operationPending.current = true;
    setBusy(operation);
    setError('');
    try {
      await action();
      return true;
    } catch (cause) {
      const description = friendlyStorageError(cause);
      setError(description);
      toast.error(operation === 'delete' ? 'Picture could not be removed' : 'Change could not be saved', { description });
      return false;
    } finally {
      operationPending.current = false;
      setBusy(null);
    }
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!Object.values(edited).some(Boolean)) return;
    await perform('save', async () => {
      const patch: PhotoPatch = {};
      if (edited.caption) patch.caption = draft.caption;
      if (edited.tags) patch.tags = draft.tags.split(',');
      if (edited.sourceUrl) patch.sourceUrl = draft.sourceUrl;
      if (edited.catIds) patch.catIds = draft.catIds;
      const updated = await updatePhoto(record.id, patch);
      setRecord(updated);
      setDraft({
        caption: updated.caption,
        tags: updated.tags.join(', '),
        sourceUrl: updated.sourceUrl ?? '',
        catIds: [...updated.catIds],
      });
      setEdited({});
      toast.success(isVideo ? 'Video saved' : 'Photo saved');
    });
  }

  async function decideTag(tag: string, accepted: boolean) {
    await perform('suggestion', async () => {
      const updated = await (accepted ? acceptSuggestedTag(record.id, tag) : rejectSuggestedTag(record.id, tag));
      setRecord(updated);
      mergeTagDecision(tag, accepted);
      toast.success(accepted ? `“${tag}” accepted` : `“${tag}” dismissed`);
    });
  }

  function mergeTagDecision(tag: string, accepted: boolean) {
    // Keep explicit tag decisions in an unsaved draft too, so saving later
    // cannot silently undo them. Leave any other text being typed intact.
    setDraft((current) => {
      const normalized = normalizeTag(tag);
      if (!accepted) {
        return { ...current, tags: current.tags.split(',').filter((value) => normalizeTag(value) !== normalized).join(',') };
      }
      if (current.tags.split(',').some((value) => normalizeTag(value) === normalized)) return current;
      const prefix = current.tags.trim().replace(/,+\s*$/, '');
      return { ...current, tags: prefix ? `${prefix}, ${tag}` : tag };
    });
  }

  async function acceptAllTags() {
    const tags = [...record.suggestedTags];
    if (!tags.length) return;
    await perform('suggestion', async () => {
      // Each decision is an atomic transaction. Reflect each completed write
      // immediately so partial progress stays honest if storage becomes full.
      for (const tag of tags) {
        setRecord(await acceptSuggestedTag(record.id, tag));
        mergeTagDecision(tag, true);
      }
      toast.success(`${tags.length} ${tags.length === 1 ? 'tag' : 'tags'} accepted`);
    });
  }

  function downloadOriginal() {
    let url: string | undefined;
    try {
      url = URL.createObjectURL(record.original);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = record.fileName;
      anchor.hidden = true;
      document.body.append(anchor);
      anchor.click();
      anchor.remove();
      toast.success('Original download started');
    } catch (cause) {
      toast.error('Download could not start', { description: friendlyStorageError(cause) });
    } finally {
      if (url) {
        const downloadUrl = url;
        // Give the browser time to take ownership of the original download.
        window.setTimeout(() => URL.revokeObjectURL(downloadUrl), 1_000);
      }
    }
  }

  const hasEdits = Object.values(edited).some(Boolean);
  const saving = busy === 'save';

  return (
    <>
      <Modal
        isOpen
        size="xl"
        overlayClassName="mobile-sheet"
        className="mobile-sheet-panel"
        isDismissable={!busy && !confirmDelete}
        isKeyboardDismissDisabled={Boolean(busy)}
        onOpenChange={(isOpen) => { if (!isOpen && !operationPending.current) onClose(); }}
      >
        <ModalHeader title={isVideo ? 'Video details' : 'Photo details'} showCloseButton={!busy} />
        <ModalBody>
          <div className="detail-grid">
            <div className="form-stack">
              {isVideo && videoUrl ? (
                <video
                  ref={videoElement}
                  className="detail-image"
                  src={videoUrl}
                  poster={previewUrl || undefined}
                  controls
                  playsInline
                  preload="metadata"
                  aria-label={record.caption || 'Saved cat video'}
                  onError={() => setPlaybackError(true)}
                />
              ) : previewUrl && (
                <img
                  className="detail-image"
                  src={previewUrl}
                  alt={record.caption || record.analysis?.description || 'Your saved cat picture'}
                  width={record.width}
                  height={record.height}
                />
              )}
              {playbackError && <p className="text-body-2-regular text-text-error-primary" role="status">This browser can’t play the video. Download the original to open it in another player.</p>}
              <div className="grid grid-cols-2 gap-3">
                <Button
                  variant={record.favorite ? 'primary' : 'secondary'}
                  className="min-h-11"
                  leadingIcon={record.favorite ? RiHeartFill : RiHeartLine}
                  aria-pressed={record.favorite}
                  disabled={Boolean(busy)}
                  onClick={() => void perform('favorite', async () => {
                    const updated = await updatePhoto(record.id, { favorite: !record.favorite });
                    setRecord(updated);
                    toast.success(updated.favorite ? 'Added to favorites' : 'Removed from favorites');
                  })}
                >
                  {record.favorite ? 'Favorited' : 'Favorite'}
                </Button>
                <Button variant="secondary" className="min-h-11" leadingIcon={RiDownload2Line} onClick={downloadOriginal}>Download</Button>
                {typeof navigator.share === 'function' && <Button variant="secondary" className="col-span-2 min-h-11" leadingIcon={RiShareLine} onClick={shareOriginal}>Share original</Button>}
              </div>
              <p className="muted text-body-2-regular" role="status">
                Saved on this device · Original quality
              </p>
            </div>

            <form id={formId} className="form-stack" onSubmit={(event) => void save(event)}>
              <Textarea
                label="Caption"
                placeholder="Add a caption"
                value={draft.caption}
                onChange={(value) => edit('caption', value)}
                maxLength={4000}
                rows={2}
                inputClassName="text-headline-regular"
                isDisabled={saving}
              />
              <fieldset className="form-stack" disabled={saving}>
                <legend className="mb-2 text-body-medium text-text-primary">{isVideo ? 'Cats in this video' : 'Cats in this photo'}</legend>
                {cats.length ? (
                  <div className="inline-actions">
                    {cats.map((cat) => {
                      const selected = draft.catIds.includes(cat.id);
                      return (
                        <Button
                          key={cat.id}
                          variant={selected ? 'primary' : 'secondary'}
                          leadingIcon={selected ? RiCheckLine : RiAddLine}
                          className={cx('tag min-h-11 rounded-full px-3', selected && 'tag-selected')}
                          aria-pressed={selected}
                          onClick={() => edit('catIds', selected ? draft.catIds.filter((id) => id !== cat.id) : [...draft.catIds, cat.id])}
                        >
                          {cat.name}
                        </Button>
                      );
                    })}
                  </div>
                ) : <p className="muted text-body-2-regular">Add a cat from the Cats tab, then select them here.</p>}
              </fieldset>
              <Input
                label="Tags"
                hint="Separate tags with commas."
                placeholder="sleepy, loaf, sunbeam"
                value={draft.tags}
                onChange={(value) => edit('tags', value)}
                maxLength={3000}
                fieldClassName="min-h-11"
                inputClassName="text-headline-regular"
                isDisabled={saving}
              />

              <section className="suggestion-box form-stack" aria-label="Tag suggestions">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <p className="text-body-medium text-text-primary">Suggestions</p>
                  <Button
                    variant="secondary"
                    className="min-h-11"
                    leadingIcon={RiMagicLine}
                    disabled={analyzing || Boolean(busy)}
                    aria-busy={analyzing}
                    onClick={() => onAnalyze(record)}
                  >
                    {analyzing ? 'Finding tags…' : isVideo ? 'Tag this frame' : 'Suggest tags'}
                  </Button>
                </div>
                {isVideo && <p className="muted text-body-2-regular">Suggestions use the thumbnail frame, not the full video.</p>}
                {analyzing && <p className="muted text-body-2-regular" role="status">{isVideo ? 'Checking the frame…' : 'Checking the photo…'}</p>}
                {!analyzing && record.analysisStatus === 'failed' && (
                  <p className="text-body-2-regular text-text-error-primary" role="status">Couldn’t get suggestions. Try again.</p>
                )}
                {record.suggestedTags.length > 0 && (
                  <>
                    <p className="muted text-body-2-regular">Tap a tag to accept it. Dismiss anything that doesn’t fit.</p>
                    <ul className="flex flex-col gap-2">
                      {record.suggestedTags.map((tag) => (
                        <li key={tag} className="flex items-center gap-2">
                          <Button
                            variant="secondary"
                            className="min-h-11 min-w-0 flex-1 justify-start whitespace-normal px-3 text-start"
                            leadingIcon={RiCheckLine}
                            disabled={Boolean(busy)}
                            aria-label={`Accept suggested tag ${tag}`}
                            onClick={() => void decideTag(tag, true)}
                          >{tag}</Button>
                          <Button variant="ghost" className="min-h-11 min-w-11" iconOnly leadingIcon={RiCloseLine} disabled={Boolean(busy)} aria-label={`Dismiss suggested tag ${tag}`} onClick={() => void decideTag(tag, false)} />
                        </li>
                      ))}
                    </ul>
                    <Button className="min-h-11 w-full" leadingIcon={RiCheckLine} disabled={Boolean(busy)} onClick={() => void acceptAllTags()}>
                      {busy === 'suggestion' ? 'Saving tags…' : `Accept all (${record.suggestedTags.length})`}
                    </Button>
                  </>
                )}
                {record.analysis?.description && (
                  <div className="form-stack">
                    <p className="text-body-medium text-text-primary">{isVideo ? 'Suggested frame caption' : 'Suggested caption'}</p>
                    <p className="text-body-2-regular" dir="auto">{record.analysis.description}</p>
                    <div className="inline-actions">
                      <Button
                        variant="secondary"
                        className="min-h-11"
                        disabled={saving}
                        onClick={() => {
                          edit('caption', record.analysis!.description!.slice(0, 4000));
                          toast.info('Caption added', { description: 'Tap Save to keep it.' });
                        }}
                      >Use caption</Button>
                    </div>
                  </div>
                )}
              </section>

              <details className="border-t border-separator-border">
                <summary className="min-h-11 cursor-pointer py-3 text-body-medium text-text-primary outline-none focus-visible:ring-2 focus-visible:ring-border-focus-ring">{isVideo ? 'Video info' : 'Photo info'}</summary>
                <div className="flex flex-col gap-4 pt-2">
                  <p className="muted text-body-2-regular break-all" dir="auto">{record.fileName}</p>
                  <dl className="grid grid-cols-2 gap-x-4 gap-y-3 text-body-2-regular">
                    <div><dt className="muted">Original size</dt><dd>{formatSize(record.byteSize)}</dd></div>
                    <div><dt className="muted">Dimensions</dt><dd>{record.width} × {record.height}</dd></div>
                    <div><dt className="muted">Format</dt><dd>{record.mimeType === 'video/quicktime' ? 'MOV' : record.mimeType.replace(/^(image|video)\//, '').toUpperCase()}</dd></div>
                    {isVideo && record.duration !== undefined && <div><dt className="muted">Duration</dt><dd>{formatDuration(record.duration)}</dd></div>}
                    <div><dt className="muted">Added</dt><dd>{formatDate(record.importedAt)}</dd></div>
                    {record.capturedAt && <div className="col-span-2"><dt className="muted">Taken</dt><dd>{formatDate(record.capturedAt)}</dd></div>}
                  </dl>
                  <Input
                    label="Source link"
                    leadingIcon={RiLink}
                    type="url"
                    validationBehavior="aria"
                    inputDir="ltr"
                    placeholder="https://…"
                    value={draft.sourceUrl}
                    onChange={(value) => edit('sourceUrl', value)}
                    maxLength={2048}
                    fieldClassName="min-h-11"
                    inputClassName="text-headline-regular"
                    isDisabled={saving}
                  />
                  {record.analysis && <p className="muted text-caption-1-regular break-words">Suggestions: {record.analysis.source === 'cloud' ? 'cloud vision' : 'device analysis'} · {record.analysis.model} · {formatDate(record.analysis.analysedAt)}</p>}
                  <Button variant="ghost" className="min-h-11 justify-start" leadingIcon={RiDeleteBinLine} disabled={Boolean(busy)} onClick={() => setConfirmDelete(true)}>{isVideo ? 'Remove video' : 'Remove photo'}</Button>
                </div>
              </details>
              {error && <p className="text-body-2-regular text-text-error-primary" role="alert">{error}</p>}
            </form>
          </div>
        </ModalBody>
        <ModalFooter className="grid grid-cols-2 gap-3 sm:flex">
          <Button className="min-h-11" variant="secondary" disabled={Boolean(busy)} onClick={onClose}>Close</Button>
          <Button className="min-h-11" type="submit" form={formId} disabled={!hasEdits || Boolean(busy)} aria-busy={saving}>{saving ? 'Saving…' : 'Save'}</Button>
        </ModalFooter>
      </Modal>

      <AlertDialog
        isOpen={confirmDelete}
        onOpenChange={setConfirmDelete}
        overlayClassName="mobile-sheet"
        className="mobile-sheet-panel"
        title={isVideo ? 'Remove video?' : 'Remove photo?'}
        description={record.cloudId
          ? 'The original leaves this device and its collections. Your cloud copy is kept.'
          : 'The original leaves this device and its collections. Download it first to keep a copy.'}
        confirmLabel="Remove from device"
        pendingLabel="Removing…"
        onConfirm={async () => {
          const removed = await perform('delete', async () => {
            await deletePhoto(record.id);
            toast.success(isVideo ? 'Video removed from this device' : 'Photo removed from this device');
          });
          if (!removed) throw new Error('The picture could not be removed.');
          setConfirmDelete(false);
          onClose();
        }}
      />
    </>
  );
}
