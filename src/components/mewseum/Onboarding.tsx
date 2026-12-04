import { useState } from 'react';
import { RiArrowLeftLine, RiArrowRightLine, RiLock2Line } from '@remixicon/react';
import { Button } from '@/components/base/buttons/button';
import { IconButton } from '@/components/base/buttons/icon-button';
import { Input } from '@/components/base/input/input';
import { Switch } from '@/components/base/switch/switch';
import { art, Curator, errorMessage } from '@/ui';
import { cx } from '@/utils/cx';

export interface OnboardingChoices { catName: string; deviceAi: boolean }
export function Onboarding({ onComplete }: { onComplete: (choices: OnboardingChoices) => Promise<void> }) {
  const [step, setStep] = useState(0);
  const [catName, setCatName] = useState('');
  const [deviceAi, setDeviceAi] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function finish(skip = false) {
    setBusy(true); setError('');
    try { await onComplete({ catName: skip ? '' : catName.trim(), deviceAi: !skip && deviceAi }); }
    catch (cause) { setError(errorMessage(cause)); setBusy(false); }
  }
  return <main className="onboarding" aria-labelledby="onboarding-title">
    <header className="onboarding-top"><span className="onboarding-brand">mewseum<span className="brand-dot">.</span></span>{step > 0 && <IconButton icon={RiArrowLeftLine} aria-label="Previous setup step" onClick={() => setStep(step - 1)} disabled={busy} />}</header>
    <div className="onboarding-body">
      {step === 0 ? <><img className="onboarding-art" src={art('cat-pile.webp')} alt="A cuddle pile of five happy illustrated cats" width="1024" height="512" /><p className="handwritten">for the proudly cat-obsessed</p><h1 id="onboarding-title">A camera roll,<br />just for cats.</h1><p className="muted text-body-regular">Photos, videos, and all their weird little moments. In one place that feels like yours.</p><div className="privacy-note text-body-regular"><RiLock2Line size={18} /><span>Your memories stay on your device. No account needed.</span></div></> : step === 1 ? <><Curator className="onboarding-mimi" /><p className="handwritten">the main character</p><h1 id="onboarding-title">Who’s your<br />first cat?</h1><p className="muted text-body-regular">A name is enough. Add nicknames, notes, and photos whenever you like.</p><Input label="Cat’s name (optional)" placeholder="e.g. Miso" value={catName} onChange={setCatName} maxLength={100} fieldClassName="min-h-12" inputClassName="text-headline-regular" /><p className="muted text-caption-1-regular">No cat of your own? Leave this blank and collect the cats you love.</p></> : <><Curator className="onboarding-mimi" /><p className="handwritten">meet your tiny organizer</p><h1 id="onboarding-title">Let Mimi<br />lend a paw.</h1><p className="muted text-body-regular">Optional device AI suggests tags and finds photos by what’s in them. You decide what to keep.</p><div className="onboarding-ai"><Switch isSelected={deviceAi} onChange={setDeviceAi}>Download device AI</Switch><p className="muted text-caption-1-regular">About 55 MB of model and runtime files, plus app files. Images and video preview frames are processed on this device. New imports are organized automatically while Mewseum is open.</p></div><p className="muted text-caption-1-regular">You can do this later in Settings. Your album works without AI.</p></>}
      {error && <p role="alert" className="error-text text-body-regular">{error}</p>}
    </div>
    <footer className="onboarding-footer"><div className="onboarding-dots" aria-label={`Step ${step + 1} of 3`}>{[0, 1, 2].map(index => <span key={index} className={cx(index === step && 'active')} />)}</div><Button className="onboarding-next" trailingIcon={RiArrowRightLine} disabled={busy} onClick={() => step < 2 ? setStep(step + 1) : void finish()}>{busy ? 'Opening your album…' : step === 0 ? 'Make it mine' : step === 1 ? catName.trim() ? 'Meet Mimi' : 'Maybe later' : 'Open my album'}</Button>{step === 0 && <Button variant="secondary" className="text-link" disabled={busy} onClick={() => void finish(true)}>Skip setup</Button>}<span className="muted text-caption-1-regular">Your album starts empty. Every memory is yours to add.</span></footer>
  </main>;
}
