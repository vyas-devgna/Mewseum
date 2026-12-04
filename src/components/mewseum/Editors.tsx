import { useId, useState, type FormEvent } from 'react';
import { RiAddLine, RiCheckLine } from '@remixicon/react';
import { Button } from '@/components/base/buttons/button';
import { Input } from '@/components/base/input/input';
import { Modal, ModalBody, ModalFooter, ModalHeader } from '@/components/base/modal/modal';
import { Switch } from '@/components/base/switch/switch';
import { Textarea } from '@/components/base/textarea/textarea';
import { toast } from '@/components/base/toast/toast';
import { createCat, createCollection, deleteCat, deleteCollection, updateCat, updateCollection } from '@/lib/library';
import type { CatProfile, CollectionRecord } from '@/types';
import { cx } from '@/utils/cx';

type PendingAction = 'saving' | 'deleting' | null;

function commaSeparated(value: string): string[] {
  return [...new Set(value.split(',').map((item) => item.trim()).filter(Boolean))];
}

function errorMessage(error: unknown): string {
  return error instanceof Error ? error.message : 'Something went wrong. Please try again.';
}

export interface CatEditorProps {
  cat?: CatProfile | null;
  onClose: () => void;
}

export function CatEditor({ cat, onClose }: CatEditorProps) {
  const formId = useId();
  const deleteTitleId = useId();
  const [name, setName] = useState(cat?.name ?? '');
  const [nickname, setNickname] = useState(cat?.nickname ?? '');
  const [aliases, setAliases] = useState(cat?.aliases.join(', ') ?? '');
  const [note, setNote] = useState(cat?.note ?? '');
  const [pending, setPending] = useState<PendingAction>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const busy = pending !== null;

  function reportError(cause: unknown) {
    const message = errorMessage(cause);
    setError(message);
    toast.error('Could not save this change', { description: message });
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    setError(null);
    const parsedAliases = commaSeparated(aliases);
    if (!name.trim()) {
      reportError(new Error('Give this cat a name first.'));
      return;
    }
    if (parsedAliases.length > 15) {
      reportError(new Error('Keep up to 15 other names for this cat.'));
      return;
    }
    setPending('saving');
    try {
      const input = { name: name.trim(), nickname: nickname.trim(), aliases: parsedAliases, note: note.trim() };
      if (cat) await updateCat(cat.id, input);
      else await createCat(input);
      toast.success(cat ? 'Cat updated' : 'Cat added');
      onClose();
    } catch (cause) {
      reportError(cause);
    } finally {
      setPending(null);
    }
  }

  async function remove() {
    if (!cat || busy) return;
    setError(null);
    setPending('deleting');
    try {
      await deleteCat(cat.id);
      toast.success('Cat profile deleted', { description: 'All photos are still in your library.' });
      onClose();
    } catch (cause) {
      reportError(cause);
    } finally {
      setPending(null);
    }
  }

  return (
    <Modal
      isOpen
      overlayClassName="mobile-sheet"
      className="mobile-sheet-panel"
      onOpenChange={(open) => { if (!open && !busy) onClose(); }}
      isDismissable={!busy}
      isKeyboardDismissDisabled={busy}
    >
      <ModalHeader
        title={cat ? 'Edit cat' : 'Add cat'}
        showCloseButton={!busy}
      />
      <ModalBody>
        <form id={formId} onSubmit={save} className="form-stack" aria-busy={busy}>
          <Input
            label="Name"
            name="name"
            value={name}
            onChange={setName}
            placeholder="Biscuit"
            fieldClassName="min-h-11"
            inputClassName="text-headline-regular"
            isRequired
            maxLength={100}
            isDisabled={busy}
            errorMessage="Give this cat a name first."
            autoFocus
          />
          <details className="border-t border-separator-border" open={Boolean(cat?.nickname || cat?.aliases.length || cat?.note)}>
            <summary className="min-h-11 cursor-pointer py-3 text-body-medium text-text-primary outline-none focus-visible:ring-2 focus-visible:ring-border-focus-ring">Nicknames & notes</summary>
            <div className="flex flex-col gap-4 pt-2">
            <Input
            label="Nickname"
            name="nickname"
            value={nickname}
            onChange={setNickname}
            placeholder="Optional"
            fieldClassName="min-h-11"
            inputClassName="text-headline-regular"
            maxLength={100}
            isDisabled={busy}
          />
          <Input
            label="Other names"
            name="aliases"
            value={aliases}
            onChange={setAliases}
            placeholder="Bisky, Little loaf"
            hint="Separate names with commas."
            fieldClassName="min-h-11"
            inputClassName="text-headline-regular"
            isDisabled={busy}
          />
          <Textarea
            label="Notes"
            name="note"
            value={note}
            onChange={setNote}
            placeholder="Anything you want to remember"
            inputClassName="text-headline-regular"
            rows={3}
            maxLength={2000}
            isDisabled={busy}
          />
            </div>
          </details>
          {error && <p role="alert" className="text-body-regular text-text-error-primary">{error}</p>}
          {cat && (
            confirmDelete ? (
              <div role="group" aria-labelledby={deleteTitleId} className="flex flex-col gap-3 rounded-xl border border-border-error-default p-4">
                <p id={deleteTitleId} className="text-body-medium text-text-primary">Delete {cat.name}’s profile?</p>
                <p className="muted">Photos are kept. Collections using this cat keep their current photos.</p>
                <div className="inline-actions">
                  <Button type="button" className="min-h-11" variant="secondary" disabled={busy} onClick={() => setConfirmDelete(false)} autoFocus>Keep cat</Button>
                  <Button type="button" className="min-h-11" variant="danger" disabled={busy} onClick={remove}>{pending === 'deleting' ? 'Deleting…' : 'Delete cat'}</Button>
                </div>
              </div>
            ) : (
              <div className="inline-actions">
                <Button type="button" className="min-h-11" variant="ghost" disabled={busy} onClick={() => { setError(null); setConfirmDelete(true); }}>Delete cat</Button>
              </div>
            )
          )}
        </form>
      </ModalBody>
      <ModalFooter className="grid grid-cols-2 gap-3 sm:flex">
        <Button type="button" className="min-h-11" variant="secondary" disabled={busy} onClick={onClose}>Cancel</Button>
        <Button type="submit" className="min-h-11" form={formId} disabled={busy || confirmDelete}>{pending === 'saving' ? 'Saving…' : cat ? 'Save' : 'Add cat'}</Button>
      </ModalFooter>
    </Modal>
  );
}

export interface CollectionEditorProps {
  collection?: CollectionRecord | null;
  cats: CatProfile[];
  onClose: () => void;
}

export function CollectionEditor({ collection, cats, onClose }: CollectionEditorProps) {
  const formId = useId();
  const deleteTitleId = useId();
  const [name, setName] = useState(collection?.name ?? '');
  const [description, setDescription] = useState(collection?.description ?? '');
  const [smart, setSmart] = useState(collection ? collection.rule !== undefined : true);
  const [tags, setTags] = useState(collection?.rule?.tags?.join(', ') ?? '');
  const [catIds, setCatIds] = useState<string[]>(collection?.rule?.catIds ?? []);
  const [favoritesOnly, setFavoritesOnly] = useState(collection?.rule?.favoritesOnly ?? false);
  const [pending, setPending] = useState<PendingAction>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const busy = pending !== null;
  const hasFilters = commaSeparated(tags).length > 0 || catIds.length > 0 || favoritesOnly;

  function reportError(cause: unknown) {
    const message = errorMessage(cause);
    setError(message);
    toast.error('Could not save this change', { description: message });
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    setError(null);
    const parsedTags = commaSeparated(tags);
    if (!name.trim()) {
      reportError(new Error('Give this collection a name first.'));
      return;
    }
    if (smart && parsedTags.length > 50) {
      reportError(new Error('Use up to 50 tags in a smart collection.'));
      return;
    }
    setPending('saving');
    try {
      const input = {
        name: name.trim(),
        description: description.trim(),
        rule: smart ? { catIds, tags: parsedTags, favoritesOnly } : undefined,
      };
      if (collection) await updateCollection(collection.id, input);
      else await createCollection(input);
      toast.success(collection ? 'Collection updated' : 'Collection created');
      onClose();
    } catch (cause) {
      reportError(cause);
    } finally {
      setPending(null);
    }
  }

  async function remove() {
    if (!collection || busy) return;
    setError(null);
    setPending('deleting');
    try {
      await deleteCollection(collection.id);
      toast.success('Collection deleted', { description: 'All photos are still in your library.' });
      onClose();
    } catch (cause) {
      reportError(cause);
    } finally {
      setPending(null);
    }
  }

  function toggleCat(id: string) {
    setCatIds((current) => current.includes(id) ? current.filter((catId) => catId !== id) : [...current, id]);
  }

  return (
    <Modal
      isOpen
      overlayClassName="mobile-sheet"
      className="mobile-sheet-panel"
      onOpenChange={(open) => { if (!open && !busy) onClose(); }}
      isDismissable={!busy}
      isKeyboardDismissDisabled={busy}
    >
      <ModalHeader
        title={collection ? 'Edit collection' : 'New collection'}
        showCloseButton={!busy}
      />
      <ModalBody>
        <form id={formId} onSubmit={save} className="form-stack" aria-busy={busy}>
          <Input
            label="Collection name"
            name="name"
            value={name}
            onChange={setName}
            placeholder="Sleepy cats"
            fieldClassName="min-h-11"
            inputClassName="text-headline-regular"
            isRequired
            maxLength={100}
            isDisabled={busy}
            errorMessage="Give this collection a name first."
            autoFocus
          />
          <details className="border-t border-separator-border" open={Boolean(collection?.description)}>
            <summary className="min-h-11 cursor-pointer py-3 text-body-medium text-text-primary outline-none focus-visible:ring-2 focus-visible:ring-border-focus-ring">Description (optional)</summary>
          <Textarea
            label="Description"
            name="description"
            value={description}
            onChange={setDescription}
            placeholder="Add a description"
            inputClassName="text-headline-regular"
            rows={2}
            maxLength={2000}
            isDisabled={busy}
          />
          </details>
          <div className="flex flex-col gap-2">
            <Switch className="min-h-11" isSelected={smart} onChange={setSmart} isDisabled={busy}>Add matching photos automatically</Switch>
            <p className="muted">{smart ? 'Choose the filters below.' : 'Add photos to this collection yourself.'}</p>
            {!smart && collection?.rule && <p className="muted">Only manually added photos stay here. Your library is unchanged.</p>}
          </div>
          {smart && (
            <>
              <fieldset disabled={busy} className="flex min-w-0 flex-col gap-2 border-0 p-0">
                <legend className="mb-2 text-body-medium text-text-primary">Cats to include</legend>
                {cats.length ? (
                  <div className="inline-actions flex-wrap">
                    {cats.map((cat) => (
                      <Button
                        key={cat.id}
                        type="button"
                        variant={catIds.includes(cat.id) ? 'primary' : 'secondary'}
                        leadingIcon={catIds.includes(cat.id) ? RiCheckLine : RiAddLine}
                        className={cx('tag min-h-11 rounded-full px-3', catIds.includes(cat.id) && 'tag-selected')}
                        aria-pressed={catIds.includes(cat.id)}
                        disabled={busy}
                        onClick={() => toggleCat(cat.id)}
                      >
                        {cat.name}
                      </Button>
                    ))}
                  </div>
                ) : <p className="muted">Add a cat profile to filter by their name.</p>}
                <p className="muted">{catIds.length ? 'Matches every selected cat.' : 'No selection includes any cat.'}</p>
              </fieldset>
              <Input
                label="Tags to include"
                name="tags"
                value={tags}
                onChange={setTags}
                placeholder="sleeping, sunbeam"
                hint="Use commas. Matches every tag."
                fieldClassName="min-h-11"
                inputClassName="text-headline-regular"
                isDisabled={busy}
              />
              <Switch className="min-h-11" isSelected={favoritesOnly} onChange={setFavoritesOnly} isDisabled={busy}>Favorites only</Switch>
              <p className="muted">{hasFilters ? 'Photos must match every filter.' : 'No filters: your whole library will appear here.'}</p>
              <details className="border-t border-separator-border">
                <summary className="min-h-11 cursor-pointer py-3 text-body-medium text-text-primary outline-none focus-visible:ring-2 focus-visible:ring-border-focus-ring">How automatic collections work</summary>
                <p className="muted">Matching photos appear automatically. Photos you add stay included; photos you remove stay excluded.</p>
              </details>
            </>
          )}
          {error && <p role="alert" className="text-body-regular text-text-error-primary">{error}</p>}
          {collection && (
            confirmDelete ? (
              <div role="group" aria-labelledby={deleteTitleId} className="flex flex-col gap-3 rounded-xl border border-border-error-default p-4">
                <p id={deleteTitleId} className="text-body-medium text-text-primary">Delete “{collection.name}”?</p>
                <p className="muted">Photos stay in your library and other collections.</p>
                <div className="inline-actions">
                  <Button type="button" className="min-h-11" variant="secondary" disabled={busy} onClick={() => setConfirmDelete(false)} autoFocus>Keep collection</Button>
                  <Button type="button" className="min-h-11" variant="danger" disabled={busy} onClick={remove}>{pending === 'deleting' ? 'Deleting…' : 'Delete collection'}</Button>
                </div>
              </div>
            ) : (
              <div className="inline-actions">
                <Button type="button" className="min-h-11" variant="ghost" disabled={busy} onClick={() => { setError(null); setConfirmDelete(true); }}>Delete collection</Button>
              </div>
            )
          )}
        </form>
      </ModalBody>
      <ModalFooter className="grid grid-cols-2 gap-3 sm:flex">
        <Button type="button" className="min-h-11" variant="secondary" disabled={busy} onClick={onClose}>Cancel</Button>
        <Button type="submit" className="min-h-11" form={formId} disabled={busy || confirmDelete}>{pending === 'saving' ? 'Saving…' : collection ? 'Save' : 'Create collection'}</Button>
      </ModalFooter>
    </Modal>
  );
}
