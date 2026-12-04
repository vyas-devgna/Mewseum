import { useCallback, useEffect, useMemo, useState } from 'react';
import { RiAddLine, RiArrowRightLine, RiBookOpenLine, RiCameraLine, RiCheckLine, RiCloudLine, RiDownloadLine, RiFolder3Line, RiHeart3Fill, RiHeart3Line, RiHome5Line, RiImage2Line, RiInformationLine, RiLeafLine, RiMoonClearLine, RiSettings3Line, RiShuffleLine, RiSparkling2Line, RiSunLine, RiWifiOffLine, RiPlayMiniFill, RiArrowUpDownLine } from '@remixicon/react';
import { Button } from '@/components/base/buttons/button';
import { IconButton } from '@/components/base/buttons/icon-button';
import { SearchField } from '@/components/base/search-field/search-field';
import { Modal, ModalHeader, ModalBody, ModalFooter } from '@/components/base/modal/modal';
import { FileUpload } from '@/components/base/file-upload/file-upload';
import { Toaster, toast } from '@/components/base/toast/toast';
import { cx } from '@/utils/cx';
import { PhotoDialog } from '@/components/mewseum/PhotoDialog';
import { CatEditor, CollectionEditor } from '@/components/mewseum/Editors';
import { SettingsDialog } from '@/components/mewseum/SettingsDialog';
import { loadLibrary, importFiles, updatePhoto, applyAnalysis, updateCollection } from './lib/library';
import { LIBRARY_CHANGE_EVENT } from './lib/db';
import { collectionPhotos, curateExhibition, searchPhotos, visibleTags } from './lib/search';
import { getVault, createVault, analyzePhoto } from './cloud';
import { usePwa } from './pwa';
import { useAutomation } from './automation';
import { AlbumPicker } from '@/components/mewseum/AlbumPicker';
import { art, Curator, errorMessage, formatBytes, samplePhotos, usePhotoUrls, type GalleryPhoto } from './ui';
import type { CatProfile, CollectionRecord, ImportResult, LibrarySnapshot, PhotoRecord } from './types';

type Page = 'home' | 'library' | 'cats' | 'collections';
const navigation = [{ id: 'home' as const, label: 'The gallery', icon: RiHome5Line }, { id: 'library' as const, label: 'All photos', icon: RiImage2Line }, { id: 'cats' as const, label: 'The cat club', icon: RiHeart3Line }, { id: 'collections' as const, label: 'Collections', icon: RiFolder3Line }];
const emptyLibrary: LibrarySnapshot = { photos: [], cats: [], collections: [] };
const moodFilters = [{ label: 'All moments', value: '' }, { label: 'Sleepy', value: 'sleeping' }, { label: 'Loaves', value: 'loaf' }, { label: 'Playtime', value: 'play' }, { label: 'Boxes', value: 'box' }];

function PhotoCard({ photo, onOpen, onFavorite, selecting, selected }: { photo: GalleryPhoto; onOpen: () => void; onFavorite: () => void; selecting?:boolean; selected?:boolean }) {
  return <article className={cx("photo-card", selected && "is-selected")}>
    <Button variant="secondary" className="photo-open" onClick={onOpen} aria-label={`${selecting ? (selected ? 'Deselect' : 'Select') : 'Open'} ${photo.title}`} aria-pressed={selecting ? selected : undefined}>
      <span className="photo-frame"><img src={photo.src} alt={photo.alt} loading="lazy" width="512" height="512" decoding="async" />{photo.record?.mimeType.startsWith("video/") && <span className="video-badge"><RiPlayMiniFill size={14} />{Math.floor((photo.record.duration || 0) / 60)}:{String(Math.floor((photo.record.duration || 0) % 60)).padStart(2, "0")}</span>}{selecting && <span className={cx("select-badge", selected && "selected")} aria-hidden>{selected ? <RiCheckLine size={18} /> : null}</span>}</span>
      <span className="photo-caption"><span className="text-body-medium">{photo.title}</span><span className="text-caption-1-regular muted">{photo.cat || 'A little mystery'}</span></span>
    </Button>
    {!selecting && <IconButton icon={photo.favorite ? RiHeart3Fill : RiHeart3Line} className={cx('photo-heart', photo.favorite && 'is-favorite')} aria-label={photo.favorite ? `Unfavorite ${photo.title}` : `Favorite ${photo.title}`} aria-pressed={photo.favorite} onClick={onFavorite} />}
  </article>;
}

export default function App() {
  const [library, setLibrary] = useState<LibrarySnapshot>(emptyLibrary);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState('');
  const [page, setPage] = useState<Page>('home');
  const [query, setQuery] = useState('');
  const [mood, setMood] = useState('');
  const [catFilter, setCatFilter] = useState('');
  const [favorites, setFavorites] = useState(false);
  const [sampleOverride, setSampleOverride] = useState(false);
  const [sampleFavorites, setSampleFavorites] = useState<string[]>([]);
  const [selectedPhoto, setSelectedPhoto] = useState<string | null>(null);
  const [sampleDetail, setSampleDetail] = useState<GalleryPhoto | null>(null);
  const [catEditor, setCatEditor] = useState<CatProfile | 'new' | null>(null);
  const [collectionEditor, setCollectionEditor] = useState<CollectionRecord | 'new' | null>(null);
  const [activeCollection, setActiveCollection] = useState<string | null>(null);
  const [uploadOpen, setUploadOpen] = useState(false);
  const [importResult, setImportResult] = useState<ImportResult | null>(null);
  const [busy, setBusy] = useState(false);
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [installOpen, setInstallOpen] = useState(false);
  const [exhibition, setExhibition] = useState<GalleryPhoto[] | null>(null);
  const [analyzeTarget, setAnalyzeTarget] = useState<PhotoRecord | null>(null);
  const [analyzing, setAnalyzing] = useState(false);
  const [online, setOnline] = useState(navigator.onLine);
  const [dark, setDark] = useState(() => { try { return localStorage.getItem('mewseum:theme') === 'dark'; } catch { return false; } });
  const pwa = usePwa();
  const automation = useAutomation();
  const [mediaFilter, setMediaFilter] = useState<'all' | 'image' | 'video'>('all');
  const [oldestFirst, setOldestFirst] = useState(false);
  const [selecting, setSelecting] = useState(false);
  const [selection, setSelection] = useState<string[]>([]);
  const [albumPickerOpen, setAlbumPickerOpen] = useState(false);
  const [visibleCount, setVisibleCount] = useState(40);
  const urls = usePhotoUrls(library.photos);
  const reload = useCallback(async () => {
    try { setLibrary(await loadLibrary()); setLoadError(''); }
    catch (error) { setLoadError(errorMessage(error)); }
    finally { setLoading(false); }
  }, []);
  useEffect(() => {
    void reload();
    window.addEventListener(LIBRARY_CHANGE_EVENT, reload);
    window.addEventListener('focus', reload);
    const connected = () => setOnline(navigator.onLine);
    window.addEventListener('online', connected); window.addEventListener('offline', connected);
    return () => { window.removeEventListener(LIBRARY_CHANGE_EVENT, reload); window.removeEventListener('focus', reload); window.removeEventListener('online', connected); window.removeEventListener('offline', connected); };
  }, [reload]);
  useEffect(() => {
    document.documentElement.classList.toggle('dark', dark);
    try { localStorage.setItem('mewseum:theme', dark ? 'dark' : 'light'); } catch { /* The archive does not depend on localStorage. */ }
  }, [dark]);
  useEffect(() => {
    const handler = (event: KeyboardEvent) => { if ((event.metaKey || event.ctrlKey) && event.key === 'k') { event.preventDefault(); document.querySelector<HTMLInputElement>('[type="search"]')?.focus(); } };
    window.addEventListener('keydown', handler); return () => window.removeEventListener('keydown', handler);
  }, []);

  const isSample = sampleOverride || (library.photos.length === 0 && library.cats.length === 0 && library.collections.length === 0);
  const realPhotos: GalleryPhoto[] = useMemo(() => library.photos.map(photo => ({ id: photo.id, src: urls[photo.id] || '', title: photo.caption || photo.fileName, cat: library.cats.filter(cat => photo.catIds.includes(cat.id)).map(cat => cat.name).join(' & '), tags: visibleTags(photo), favorite: photo.favorite, sample: false, alt: photo.caption || `Cat picture: ${photo.fileName}`, record: photo })), [library, urls]);
  const allPhotos = isSample ? samplePhotos.map(photo => ({ ...photo, favorite: sampleFavorites.includes(photo.id) })) : realPhotos;
  const currentCollection = library.collections.find(collection => collection.id === activeCollection);
  const filteredPhotos = useMemo(() => {
    if (isSample) {
      const normalized = query.toLowerCase().replace(/\b(sleepy|asleep|napping)\b/g, 'sleeping').replace(/\b(show|me|my|the|a|cat|cats|pictures|photos|of|in)\b/g, ' ').trim().split(/\s+/).filter(Boolean);
      return allPhotos.filter(photo => {
        const text = [photo.title, photo.cat, ...photo.tags].join(' ').toLowerCase().replace(/sleepy/g, 'sleeping');
        return normalized.every(term => text.includes(term)) && (!favorites || photo.favorite) && (!mood || text.includes(mood)) && (!catFilter || photo.cat === catFilter);
      });
    }
    const source = currentCollection ? collectionPhotos(currentCollection, library.photos) : library.photos;
    const ids = new Set(searchPhotos(source, library.cats, query, { favoritesOnly: favorites, tag: mood || undefined, catId: catFilter || undefined }).map(photo => photo.id));
    return realPhotos.filter(photo => ids.has(photo.id));
  }, [allPhotos, isSample, query, favorites, mood, catFilter, currentCollection, library, realPhotos]);
  const displayedPhotos = filteredPhotos.filter(photo => mediaFilter === 'all' || (photo.record?.mimeType.startsWith('video/') ? 'video' : 'image') === mediaFilter).sort((a, b) => oldestFirst ? (a.record?.importedAt || '').localeCompare(b.record?.importedAt || '') : (b.record?.importedAt || '').localeCompare(a.record?.importedAt || ''));
  useEffect(() => { setVisibleCount(40); }, [query, mood, catFilter, mediaFilter, favorites, activeCollection, page]);
  const bytes = library.photos.reduce((sum, photo) => sum + photo.byteSize, 0);
  const actualPhoto = library.photos.find(photo => photo.id === selectedPhoto) || null;
  const photoCount = library.photos.length;
  const catsForNav = library.cats.length ? library.cats.map(cat => ({ id: cat.id, name: cat.name, src: realPhotos.find(photo => photo.record?.catIds.includes(cat.id))?.src })) : [{ id: 'Biscuit', name: 'Biscuit', src: art('biscuit-1.webp') }, { id: 'Miso', name: 'Miso', src: art('miso-1.webp') }];

  function navigate(next: Page) { setPage(next); setQuery(''); setMood(''); setFavorites(false); setCatFilter(''); setActiveCollection(null); setMediaFilter('all'); setSelecting(false); setSelection([]); window.scrollTo({ top: 0, behavior: 'instant' }); }
  function openUpload() { setImportResult(null); setUploadOpen(true); }
  function openPhoto(photo: GalleryPhoto) { if (photo.sample) setSampleDetail(photo); else setSelectedPhoto(photo.id); }
  async function favorite(photo: GalleryPhoto) {
    if (photo.sample) setSampleFavorites(current => current.includes(photo.id) ? current.filter(id => id !== photo.id) : [...current, photo.id]);
    else try { await updatePhoto(photo.id, { favorite: !photo.favorite }); } catch (error) { toast.error(errorMessage(error)); }
  }
  async function handleImport(files: File[], progress: (percent: number) => void) {
    setBusy(true); setImportResult(null);
    try {
      const result = await importFiles(files, { onProgress: (done, total) => progress(done / total * 100) });
      setImportResult(result);
      void automation.enqueueImported(result.imported).catch(error => toast.error(errorMessage(error)));
      if (result.imported.length) { setSampleOverride(false); navigate('library'); toast.success(`${result.imported.length} little moment${result.imported.length === 1 ? '' : 's'} safely kept on this device.`); }
      await reload();
    } finally { setBusy(false); }
  }
  function toggleSelection(id: string) { setSelection(current => current.includes(id) ? current.filter(item => item !== id) : [...current, id]); }
  async function favoriteSelection() { try { await Promise.all(selection.map(id => updatePhoto(id, { favorite: true }))); setSelecting(false); setSelection([]); toast.success('Added to your favorites.'); } catch (error) { toast.error(errorMessage(error)); } }
  async function removeSelectionFromAlbum() { if (!currentCollection) return; try { await updateCollection(currentCollection.id, { photoIds: currentCollection.photoIds.filter(id => !selection.includes(id)), excludedPhotoIds: [...new Set([...currentCollection.excludedPhotoIds, ...selection])] }); setSelection([]); setSelecting(false); toast.success('Removed from this album. Originals are still in your library.'); } catch (error) { toast.error(errorMessage(error)); } }
  function openExhibition() {
    const ids = new Set(curateExhibition(library.photos, 6).map(photo => photo.id));
    setExhibition(isSample ? allPhotos.slice(0, 6) : realPhotos.filter(photo => ids.has(photo.id)));
  }
  async function install() {
    if (pwa.canInstall) { const outcome = await pwa.install(); if (outcome === 'accepted') toast.success('A little home for your cats, on your home screen.'); else if (outcome === 'unavailable') setInstallOpen(true); }
    else setInstallOpen(true);
  }
  async function runAnalysis() {
    if (!analyzeTarget) return;
    const target = analyzeTarget; setAnalyzeTarget(null); setAnalyzing(true);
    try {
      if (!await getVault()) await createVault();
      await updatePhoto(target.id, { analysisStatus: 'processing', error: undefined });
      const result = await analyzePhoto(target);
      await applyAnalysis(target.id, { tags: result.suggestion.tags, description: result.suggestion.caption, model: result.model, source: 'cloud' });
      toast.success('A few thoughtful suggestions are ready.', { description: 'Review the tags and caption in the photo details.' });
    } catch (error) {
      await updatePhoto(target.id, { analysisStatus: 'failed', error: errorMessage(error) }).catch(() => {});
      toast.error('The curator could not finish this time.', { description: errorMessage(error), duration: 9000 });
    } finally { setAnalyzing(false); }
  }

  return <div className="app-shell">
    <a className="skip-link" href="#main">Skip to your gallery</a>

    <div className="workspace">
      <header className="topbar"><Button variant="secondary" className="mobile-brand" onClick={() => navigate('home')} aria-label="Mewseum home"><img src={art('mimi-icon192.png')} alt="" width="32" height="32" /><span>mewseum<span className="brand-dot">.</span></span></Button><div className="topbar-actions"><IconButton icon={RiSettings3Line} aria-label="Open settings" onClick={() => setSettingsOpen(true)} className="settings-icon" /><Button leadingIcon={RiAddLine} className="primary-action add-action" onClick={openUpload} disabled={busy}>Add photos</Button></div></header>
      {!online && <div className="connection-banner text-body-regular"><RiWifiOffLine size={17} />You’re offline. Your saved photos are still right here.</div>}
      {pwa.updateAvailable && <div className="connection-banner text-body-regular">A fresh little update is ready.<Button variant="ghost" size="small" disabled={busy || analyzing} onClick={() => void pwa.applyUpdate()}>Update app</Button></div>}
      <main id="main" className="main-content">
        {loadError && <div role="alert" className="error-panel"><p>{loadError}</p><Button variant="secondary" onClick={reload}>Try again</Button></div>}
        <div className={cx('page-heading', page === 'home' && 'home-heading')}><div><p className="handwritten greeting">{page === 'home' ? 'hi, cat person ♡' : page === 'library' ? 'every one is a keeper' : page === 'cats' ? 'the main characters' : 'all your favorite things'}</p><h1>{page === 'home' ? 'Today, in cats.' : page === 'library' ? currentCollection?.name || (favorites ? 'Your favorites' : 'Your photos') : page === 'cats' ? 'The cat club' : 'Collections'}</h1>{page !== 'home' && <p className="muted text-body-regular">{page === 'library' ? currentCollection?.description || (isSample ? 'A peek at what your gallery could be.' : `${photoCount} photos. A lot of feelings.`) : page === 'cats' ? 'A home for every cat you love.' : 'Little groups of things that make you smile.'}</p>}</div>{page === 'home' ? <Curator className="greeting-cat" /> : page === 'cats' ? <IconButton icon={RiAddLine} aria-label="Add a cat" className="round-add" onClick={() => setCatEditor('new')} /> : page === 'collections' ? <IconButton icon={RiAddLine} aria-label="New collection" className="round-add" onClick={() => setCollectionEditor('new')} /> : <IconButton icon={favorites ? RiHeart3Fill : RiHeart3Line} className={cx('round-add', favorites && 'is-favorite')} aria-label="Show favorites" aria-pressed={favorites} onClick={() => setFavorites(!favorites)} />}</div>
        {page === 'library' && <SearchField aria-label="Search your cat pictures" placeholder="Try “Miso sleeping in a box”" value={query} onChange={setQuery} className="library-search" fieldClassName="search-shell" />}
        {page === 'home' && <>
          <section className="daily-card" aria-labelledby="daily-caption"><span className="paper-tape" aria-hidden /><div className="daily-photo"><img src={isSample ? art('hero.webp') : realPhotos[0]?.src || art('hero.webp')} alt={isSample ? 'Biscuit having a very good nap on a knitted sofa' : realPhotos[0]?.alt || 'A sleepy cat'} width="1440" height="960" fetchPriority="high" /><span className="daily-badge"><RiSunLine size={14} />{isSample ? 'TODAY’S MEW' : 'FROM YOUR CAMERA ROLL'}</span><IconButton icon={RiBookOpenLine} aria-label="Open the tiny exhibition" className="daily-open" onClick={openExhibition} /></div><div className="daily-caption"><div><h2 id="daily-caption" className="handwritten">{isSample ? 'Booked. Busy. Asleep.' : realPhotos[0]?.title || 'A place for your next favorite.'}</h2><p className="text-caption-1-regular muted">{isSample ? 'Biscuit’s very full schedule · Sample photo' : realPhotos[0]?.cat || 'From your own collection'}</p></div><Button variant="secondary" className="daily-link" trailingIcon={RiArrowRightLine} onClick={openExhibition}>Take a peek</Button></div></section>
          <div className="home-shortcuts"><Button variant="secondary" className="shortcut-card" onClick={() => navigate('cats')}><span className="mini-portraits"><img src={catsForNav[0]?.src || art('biscuit-1.webp')} alt="" /><img src={catsForNav[1]?.src || art('miso-1.webp')} alt="" /></span><span><strong>My cats</strong><small>{library.cats.length ? `${library.cats.length} very good ${library.cats.length === 1 ? 'cat' : 'cats'}` : 'Meet the muses'}</small></span><RiArrowRightLine size={16} /></Button><Button variant="secondary" className="shortcut-card shortcut-collection" onClick={() => navigate('collections')}><span className="collection-doodle"><RiFolder3Line size={24} /></span><span><strong>Collections</strong><small>{library.collections.length ? `${library.collections.length} little collections` : 'Start a little collection'}</small></span><RiArrowRightLine size={16} /></Button></div>
        </>}

        {(page === 'home' || page === 'library') && <section className="gallery-section" aria-label="Photo gallery"><div className="section-heading"><div><h2 className="serif text-title-1-medium">{page === 'home' ? (isSample ? 'A few little obsessions' : 'Your recent favorites') : query ? `Results for “${query}”` : currentCollection ? 'Inside this collection' : catFilter ? `All about ${isSample ? catFilter : library.cats.find(cat => cat.id === catFilter)?.name || 'your cat'}` : 'All the good stuff'}</h2><p className="muted text-caption-1-regular">{loading ? 'Opening your archive…' : isSample ? 'Sample gallery · Generated cat photos' : `${filteredPhotos.length} ${filteredPhotos.length === 1 ? 'memory' : 'memories'} · Kept on this device`}</p></div><div className="inline-actions">{photoCount > 0 && <Button variant="secondary" size="small" className="text-link" onClick={() => { setSampleOverride(!isSample); setCatFilter(''); setActiveCollection(null); }}>{isSample ? 'Your photos' : 'Sample gallery'}</Button>}{page === 'home' && <Button variant="secondary" size="small" className="text-link" trailingIcon={RiArrowRightLine} onClick={() => navigate('library')}>View all</Button>}</div></div><div className="filter-row" aria-label="Filter by mood">{moodFilters.map(filter => <Button variant="secondary" key={filter.value} className={cx('filter-chip', mood === filter.value && 'filter-active')} aria-pressed={mood === filter.value} onClick={() => setMood(filter.value)}>{filter.label}</Button>)}{(catFilter || currentCollection) && <Button variant="ghost" className="filter-chip" onClick={() => { setCatFilter(''); setActiveCollection(null); }}>Clear collection / cat</Button>}</div>
          {page === 'library' && !isSample && photoCount > 0 && <div className="album-toolbar"><Button variant="secondary" onClick={() => { setSelecting(!selecting); setSelection([]); }}>{selecting ? 'Done selecting' : 'Select'}</Button><Button variant="secondary" leadingIcon={RiArrowUpDownLine} onClick={() => setOldestFirst(!oldestFirst)}>{oldestFirst ? 'Oldest first' : 'Newest first'}</Button>{(['all', 'image', 'video'] as const).map(type => <Button key={type} variant="secondary" className={cx(mediaFilter === type && 'tag-selected')} aria-pressed={mediaFilter === type} onClick={() => setMediaFilter(type)}>{type === 'all' ? 'All' : type === 'image' ? 'Photos' : 'Videos'}</Button>)}</div>}
          {displayedPhotos.length > 0 ? <><div className="photo-grid">{displayedPhotos.slice(0, visibleCount).map(photo => <PhotoCard key={photo.id} photo={photo} selecting={selecting} selected={selection.includes(photo.id)} onOpen={() => selecting ? toggleSelection(photo.id) : openPhoto(photo)} onFavorite={() => void favorite(photo)} />)}</div>{visibleCount < displayedPhotos.length && <Button variant="secondary" className="load-more" onClick={() => setVisibleCount(current => current + 40)}>Show 40 more memories</Button>}</> : <div className="empty-state"><Curator /><h3 className="serif text-title-1-medium">No little faces here. Yet.</h3><p className="muted text-body-regular">{favorites ? 'Tap a heart on a photo and it will have a place here.' : 'Try a different word or add a few more memories.'}</p><div className="inline-actions"><Button variant="secondary" onClick={() => { setQuery(''); setMood(''); setFavorites(false); setCatFilter(''); }}>Clear filters</Button><Button onClick={openUpload}>Add photos</Button></div></div>}
          {query && <p className="search-explanation text-caption-1-regular muted"><RiInformationLine size={14} />Search uses names, captions, dates, filenames and tags, including unreviewed suggestions.</p>}
        </section>}

        {page === 'cats' && <img className="catclub-banner" src={art('cat-pile-small.webp')} alt="An illustrated cuddle pile of five orange, cream, and charcoal cats" width="640" height="320" />}
        {page === 'cats' && <section className="cat-grid" aria-label="Cat profiles">{library.cats.map(cat => {
          const photos = realPhotos.filter(photo => photo.record?.catIds.includes(cat.id));
          return <article className="cat-card" key={cat.id}><div className="cat-cover">{photos[0]?.src ? <img src={photos[0].src} alt={cat.name} /> : <Curator />}</div><div className="cat-copy"><span className="eyebrow">{photos.length} LITTLE MOMENTS</span><h2 className="serif text-title-1-medium">{cat.name}</h2><p className="muted text-body-regular">{cat.nickname || cat.note || 'Add a nickname or a note.'}</p><div className="inline-actions"><Button variant="secondary" onClick={() => { navigate('library'); setSampleOverride(false); setCatFilter(cat.id); }}>See photos</Button><Button variant="secondary" className="text-link" onClick={() => setCatEditor(cat)}>Edit profile</Button></div></div></article>;
        })}{!library.cats.length && <><article className="cat-card"><img className="cat-cover" src={art('biscuit-1.webp')} alt="Biscuit, a fictional orange-and-white cat" /><div className="cat-copy"><span className="eyebrow">SAMPLE RESIDENT</span><h2 className="serif text-title-1-medium">Biscuit</h2><p className="muted text-body-regular">Professional sunbeam inspector.</p><Button variant="secondary" onClick={() => { navigate('library'); setSampleOverride(true); setCatFilter('Biscuit'); }}>Meet Biscuit</Button></div></article><article className="cat-card"><img className="cat-cover" src={art('miso-1.webp')} alt="Miso, a fictional tabby cat" /><div className="cat-copy"><span className="eyebrow">SAMPLE RESIDENT</span><h2 className="serif text-title-1-medium">Miso</h2><p className="muted text-body-regular">A small cat with very big opinions.</p><Button variant="secondary" onClick={() => { navigate('library'); setSampleOverride(true); setCatFilter('Miso'); }}>Meet Miso</Button></div></article></>}<Button variant="secondary" className="add-cat-card" onClick={() => setCatEditor('new')}><RiAddLine size={28} /><span className="serif text-title-2-medium">Add your cat</span><span className="text-body-regular muted">Name, nicknames, and all their best photos.</span></Button></section>}

        {page === 'collections' && <><div className="collection-intro"><Curator /><div><h2 className="serif text-title-2-medium">They sort themselves.</h2><p className="text-body-regular muted">Choose a cat or a tag. New matching photos show up automatically.</p></div></div><section className="collection-grid" aria-label="Your collections">{library.collections.map(collection => { const photos = collectionPhotos(collection, library.photos).map(photo => realPhotos.find(item => item.id === photo.id)).filter((photo): photo is GalleryPhoto => Boolean(photo)); return <article className="collection-card" key={collection.id}><Button variant="secondary" className="collection-open" onClick={() => { navigate('library'); setSampleOverride(false); setActiveCollection(collection.id); }}><span className="collection-mosaic">{photos.length ? photos.slice(0, 3).map(photo => <img key={photo.id} src={photo.src} alt="" />) : <RiFolder3Line size={44} />}</span><span className="collection-name serif text-title-2-medium">{collection.name}</span><span className="text-caption-1-regular muted">{photos.length} moments · {collection.rule ? 'Smart collection' : 'Album'}</span></Button><Button variant="secondary" size="small" className="text-link collection-edit" onClick={() => setCollectionEditor(collection)}>Edit collection</Button></article>; })}<Button variant="secondary" className="add-cat-card" onClick={() => setCollectionEditor('new')}><RiFolder3Line size={30} /><span className="serif text-title-2-medium">Start a collection</span><span className="text-body-regular muted">Loaves. Tiny toes. All-time favorites.</span></Button></section></>}
        <footer className="page-footer"><span className="text-caption-1-regular">Cats, kept close.</span><span className="footer-paw" aria-hidden>♡</span><Button variant="secondary" className="text-link" size="small" onClick={() => setSettingsOpen(true)}><RiCloudLine size={14} />Storage & backup</Button></footer>
      </main>
    </div>
    <nav className="mobile-nav" aria-label="Mobile navigation">{navigation.map(item => <Button key={item.id} variant="secondary" className={cx('mobile-nav-button', page === item.id && 'nav-active')} onClick={() => navigate(item.id)} aria-current={page === item.id ? 'page' : undefined}><item.icon size={21} /><span>{item.id === 'home' ? 'Home' : item.id === 'library' ? 'Photos' : item.id === 'cats' ? 'Cats' : 'Collections'}</span></Button>)}</nav>

    <Modal overlayClassName="mobile-sheet" className="mobile-sheet-panel" isOpen={uploadOpen} onOpenChange={open => { if (!busy) setUploadOpen(open); }} isDismissable={!busy} size="lg"><ModalHeader title="Add photos" description="Keep the originals. We’ll handle the organizing." showCloseButton={!busy} /><ModalBody><div className="form-stack"><FileUpload onUpload={handleImport} allowedExtensions={['jpg', 'jpeg', 'png', 'webp', 'gif', 'mp4', 'webm', 'mov']} maxBytes={100 * 1024 * 1024} /><p className="text-caption-1-regular muted">Choose up to 100 photos or videos. Photos: JPEG, PNG, WebP or GIF, up to 20 MB. Videos: MP4, WebM or MOV, up to 100 MB; playback depends on your browser’s codec support. Export HEIC as JPEG first.</p><div className="privacy-note text-body-regular"><RiLeafLine size={19} /><p>Originals stay on this device. {automation.options.autoAnalyzeNewImports ? 'Automatic organizing will send small photo previews or one video frame to the curator.' : 'Cloud processing is off until you choose it in Settings.'} Export a ZIP backup for a second copy.</p></div>{importResult && <div className="import-summary" role="status"><h3 className="text-body-medium">{importResult.imported.length} saved · {importResult.duplicates.length} already here · {importResult.errors.length} couldn’t be imported</h3>{importResult.errors.map((error, index) => <p className="text-caption-1-regular" key={index}>{error.fileName}: {error.message}</p>)}{importResult.duplicates.length > 0 && <p className="muted text-caption-1-regular">Exact duplicates were skipped. Your existing captions and tags are safe.</p>}</div>}</div></ModalBody><ModalFooter><Button variant="secondary" disabled={busy} onClick={() => setUploadOpen(false)}>{importResult?.imported.length ? 'Back to my gallery' : 'Done'}</Button></ModalFooter></Modal>
    {actualPhoto && <PhotoDialog key={actualPhoto.id} photo={actualPhoto} cats={library.cats} onClose={() => setSelectedPhoto(null)} onAnalyze={setAnalyzeTarget} analyzing={analyzing || automation.status.processing === actualPhoto.id} />}
    <Modal overlayClassName="mobile-sheet" className="mobile-sheet-panel" isOpen={Boolean(sampleDetail)} onOpenChange={open => { if (!open) setSampleDetail(null); }} size="lg"><ModalHeader title={sampleDetail?.title || 'A little masterpiece'} description="Generated sample artwork · A peek at your future gallery" /><ModalBody>{sampleDetail && <div className="form-stack"><img className="sample-detail-image" src={sampleDetail.src} alt={sampleDetail.alt} /><div className="inline-actions">{sampleDetail.tags.map(tag => <span key={tag} className="tag text-caption-1-medium">{tag}</span>)}</div><p className="text-body-regular muted">This is {sampleDetail.cat}, one of our fictional muses. Import your own pictures to add captions, assign cats, review AI suggestions, and build your archive.</p></div>}</ModalBody><ModalFooter><Button onClick={() => { setSampleDetail(null); openUpload(); }}>Add my own photos</Button></ModalFooter></Modal>
    {catEditor && <CatEditor cat={catEditor === 'new' ? null : catEditor} onClose={() => setCatEditor(null)} />}
    {collectionEditor && <CollectionEditor collection={collectionEditor === 'new' ? null : collectionEditor} cats={library.cats} onClose={() => setCollectionEditor(null)} />}
    {settingsOpen && <SettingsDialog automation={automation} library={library} pwa={pwa} dark={dark} onDarkChange={setDark} onClose={() => setSettingsOpen(false)} onInstall={install} onRestore={reload} />}
    <Modal overlayClassName="mobile-sheet" className="mobile-sheet-panel" isOpen={installOpen} onOpenChange={setInstallOpen}><ModalHeader title={pwa.isStandalone ? 'Already at home.' : 'Install Mewseum'} description="Install Mewseum for an app window and easy access to your saved photos." /><ModalBody><div className="install-instructions"><img src={art('mimi-icon192.png')} alt="Mewseum app icon" width="80" height="80" /><p className="text-body-regular">{pwa.isStandalone ? 'You’re already using the installed app.' : pwa.isIOS ? 'In Safari, tap Share, then Add to Home Screen. Open Mewseum from its new icon.' : 'Open your browser’s menu and choose Install Mewseum, Install app, or Add to Home Screen. The exact wording depends on your browser.'}</p><p className="muted text-caption-1-regular">Open the app online once to prepare it for offline use. Saved photos stay in this browser’s storage. Keep a ZIP backup before clearing site data or changing browsers.</p>{pwa.registrationError && <p className="error-text text-body-regular">Offline setup: {pwa.registrationError}</p>}</div></ModalBody><ModalFooter><Button variant="secondary" onClick={() => setInstallOpen(false)}>Got it</Button></ModalFooter></Modal>
    <Modal isOpen={Boolean(exhibition)} onOpenChange={open => { if (!open) setExhibition(null); }} size="xl" className="exhibition-modal mobile-sheet-panel" overlayClassName="mobile-sheet"><ModalHeader title="Your tiny exhibition" description={isSample ? 'Six small reasons to slow down. Generated sample artwork.' : 'A finite little gallery, curated from your archive.'} /><ModalBody><div className="exhibition-grid">{exhibition?.map((photo, index) => <figure key={photo.id}><img src={photo.src} alt={photo.alt} /><figcaption><span className="eyebrow">NO. {String(index + 1).padStart(2, '0')}</span><span className="serif text-headline-medium">{photo.title}</span></figcaption></figure>)}</div><p className="exhibition-end serif text-title-2-medium">That’s the whole exhibition.<br /><em>Go give a cat some love.</em></p></ModalBody><ModalFooter><Button variant="secondary" leadingIcon={RiShuffleLine} onClick={() => setExhibition(current => current ? [...current.slice(1), current[0]] : null)}>A fresh perspective</Button><Button onClick={() => setExhibition(null)}>Lovely. Thank you.</Button></ModalFooter></Modal>
    <Modal overlayClassName="mobile-sheet" className="mobile-sheet-panel" isOpen={Boolean(analyzeTarget)} onOpenChange={open => { if (!open) setAnalyzeTarget(null); }}><ModalHeader title="A little help from your curator?" description="Get suggested tags and a caption for this picture." icon={RiSparkling2Line} /><ModalBody><div className="form-stack"><p className="text-body-regular">{analyzeTarget?.mimeType.startsWith("video/") ? "One preview frame, not the full video, will be sent to Cloudflare Workers AI." : "A smaller preview will be sent to Cloudflare Workers AI for this request."} Your original stays on your device. A private cloud vault will be created if you don’t have one yet.</p><p className="muted text-body-regular">Suggestions can be wrong. You choose which to keep. The curator describes the scene; you decide which cat is in it.</p><p className="muted text-caption-1-regular">The preview is processed by the service, so this feature is not end-to-end encrypted. No other photo is analyzed automatically.</p></div></ModalBody><ModalFooter><Button variant="secondary" onClick={() => setAnalyzeTarget(null)}>Keep it local</Button><Button disabled={!online || analyzing} leadingIcon={RiSparkling2Line} onClick={runAnalysis}>Analyze this preview</Button></ModalFooter></Modal>
    {selecting && selection.length > 0 && <div className="selection-bar"><span className="text-body-medium">{selection.length} selected</span><div className="inline-actions"><IconButton icon={RiHeart3Line} aria-label="Favorite selected memories" onClick={favoriteSelection} /><Button onClick={() => setAlbumPickerOpen(true)}>Add to album</Button>{currentCollection && <Button variant="secondary" onClick={removeSelectionFromAlbum}>Remove</Button>}</div></div>}
    {albumPickerOpen && <AlbumPicker photoIds={selection} collections={library.collections} onClose={() => setAlbumPickerOpen(false)} onDone={id => { setAlbumPickerOpen(false); navigate('library'); setActiveCollection(id); setSampleOverride(false); }} />}
    <Toaster position="bottom-end" duration={6000} />
  </div>;
}
