import { useId, useMemo, useRef, useState, type FormEvent } from 'react';
import { RiAddLine, RiFolder3Line } from '@remixicon/react';
import { Button } from '@/components/base/buttons/button';
import { Input } from '@/components/base/input/input';
import { Modal, ModalBody, ModalFooter, ModalHeader } from '@/components/base/modal/modal';
import { toast } from '@/components/base/toast/toast';
import { getDatabase } from '@/lib/db';
import { createCollection, updateCollection } from '@/lib/library';
import type { CollectionRecord } from '@/types';

export interface AlbumPickerProps {
  photoIds: string[];
  collections: CollectionRecord[];
  onClose: () => void;
  onDone: (collectionId: string) => void;
}

function albumCount(collection: CollectionRecord): string {
  const excluded = new Set(collection.excludedPhotoIds);
  const count = new Set(collection.photoIds.filter((id) => !excluded.has(id))).size;
  return collection.rule
    ? `Smart album · ${count} added directly`
    : `${count} ${count === 1 ? 'memory' : 'memories'}`;
}

export function AlbumPicker({ photoIds, collections, onClose, onDone }: AlbumPickerProps) {
  const formId = useId();
  const headingId = useId();
  const selectedIds = useMemo(() => [...new Set(photoIds.filter(Boolean))], [photoIds]);
  const [name, setName] = useState('');
  const [pending, setPending] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const busyRef = useRef(false);
  const busy = pending !== null;
  const countLabel = `${selectedIds.length} ${selectedIds.length === 1 ? 'memory' : 'memories'}`;

  function reportError(cause: unknown) {
    const message = cause instanceof Error ? cause.message : 'Please try again.';
    setError(message);
    toast.error('Could not add to album', { description: message });
  }

  async function saveAlbum(id?: string) {
    if (busyRef.current) return;
    setError(null);
    if (!selectedIds.length) {
      reportError(new Error('Select at least one memory first.'));
      return;
    }
    if (!id && !name.trim()) {
      reportError(new Error('Give your new album a name.'));
      return;
    }
    busyRef.current = true;
    setPending(id ?? 'new');
    try {
      let album: CollectionRecord;
      if (id) {
        // Read only the latest album metadata, without loading media blobs.
        const current = await (await getDatabase()).get('collections', id);
        if (!current) throw new Error('This album no longer exists. Choose another or create a new one.');
        const selected = new Set(selectedIds);
        album = await updateCollection(id, {
          photoIds: [...new Set([...current.photoIds, ...selectedIds])],
          excludedPhotoIds: current.excludedPhotoIds.filter((photoId) => !selected.has(photoId)),
        });
      } else {
        album = await createCollection({ name: name.trim(), photoIds: selectedIds });
      }
      toast.success(id ? 'Added to album' : 'Album created', { description: `${countLabel} in ${album.name}.` });
      onDone(album.id);
      onClose();
    } catch (cause) {
      reportError(cause);
    } finally {
      busyRef.current = false;
      setPending(null);
    }
  }

  function createAlbum(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void saveAlbum();
  }

  return (
    <Modal
      isOpen
      overlayClassName="mobile-sheet"
      className="mobile-sheet-panel"
      onOpenChange={(open) => { if (!open && !busyRef.current) onClose(); }}
      isDismissable={!busy}
      isKeyboardDismissDisabled={busy}
    >
      <ModalHeader
        title="Add to album"
        description={`${countLabel} selected. Choose an album or start a new one.`}
        showCloseButton={!busy}
      />
      <ModalBody>
        <div className="form-stack" aria-busy={busy}>
          {!selectedIds.length && <p role="alert" className="text-body-regular text-text-error-primary">Select at least one memory first.</p>}
          {collections.length > 0 ? (
            <section aria-labelledby={headingId} className="flex flex-col gap-2">
              <h3 id={headingId} className="text-body-medium text-text-primary">Your albums</h3>
              {collections.map((collection) => (
                <Button
                  key={collection.id}
                  variant="secondary"
                  leadingIcon={RiFolder3Line}
                  className="h-auto min-h-14 w-full justify-start rounded-xl py-3 text-start whitespace-normal [&>span]:min-w-0 [&>span]:flex-1"
                  disabled={busy || !selectedIds.length}
                  onClick={() => { void saveAlbum(collection.id); }}
                  aria-label={`Add ${countLabel} to ${collection.name}. ${albumCount(collection)}.`}
                >
                  <span className="flex min-w-0 flex-col gap-1">
                    <span className="break-words text-body-medium text-text-primary">{collection.name}</span>
                    <span className="text-caption-1-regular text-text-secondary">{pending === collection.id ? 'Adding…' : albumCount(collection)}</span>
                  </span>
                </Button>
              ))}
            </section>
          ) : <p className="text-body-regular muted">Make your first album for these memories.</p>}
          <form id={formId} onSubmit={createAlbum} className="flex flex-col gap-3 border-t border-separator-border pt-4">
            <Input
              label="New album name"
              name="albumName"
              value={name}
              onChange={setName}
              placeholder="Sunny little moments"
              isRequired
              maxLength={100}
              errorMessage="Give your new album a name."
              fieldClassName="min-h-11"
              inputClassName="text-headline-regular"
              isDisabled={busy || !selectedIds.length}
              autoFocus={collections.length === 0}
            />
            <Button
              type="submit"
              leadingIcon={RiAddLine}
              className="min-h-11"
              disabled={busy || !selectedIds.length || !name.trim()}
            >
              {pending === 'new' ? 'Creating album…' : 'Create album & add'}
            </Button>
          </form>
          {error && <p role="alert" className="text-body-regular text-text-error-primary">{error}</p>}
        </div>
      </ModalBody>
      <ModalFooter>
        <Button variant="secondary" className="min-h-11" disabled={busy} onClick={onClose}>Cancel</Button>
      </ModalFooter>
    </Modal>
  );
}
