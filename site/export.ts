import { exportArchive } from '../src/lib/archive';
import { getDatabase } from '../src/lib/db';
import { downloadBlob } from '../src/lib/download';

const button = document.querySelector<HTMLButtonElement>('#export')!;
const status = document.querySelector<HTMLParagraphElement>('#export-status')!;

button.disabled = false;
button.addEventListener('click', async () => {
  button.disabled = true;
  status.textContent = 'Reading your browser library…';
  try {
    const db = await getDatabase();
    const counts = await Promise.all([db.count('photos'), db.count('cats'), db.count('collections')]);
    if (counts.every((count) => count === 0)) {
      status.textContent = 'This browser has no saved Mewseum library. Try the browser where you added your memories.';
      return;
    }
    const archive = await exportArchive({
      onProgress: (done, total) => {
        status.textContent = `Packing ${done} of ${total} originals…`;
      },
    });
    downloadBlob(archive, `Mewseum-backup-${new Date().toISOString().slice(0, 10)}.zip`);
    status.textContent = 'ZIP download started. Open it from Mewseum’s Android settings.';
  } catch (error) {
    status.textContent = error instanceof Error ? error.message : 'Your ZIP could not be created.';
  } finally {
    button.disabled = false;
  }
});
