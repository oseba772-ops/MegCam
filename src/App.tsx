import { useEffect, useState } from 'react';
import { HomeScreen } from './components/HomeScreen';
import { WizardScreen } from './components/WizardScreen';
import { BroadcastScreen } from './components/BroadcastScreen';
import { NewsBroadcastScreen } from './components/NewsBroadcastScreen';
import { CleanFeedScreen } from './components/CleanFeedScreen';
import { GalleryScreen } from './components/GalleryScreen';
import { SettingsScreen } from './components/SettingsScreen';
import { RemoteControllerScreen } from './components/RemoteControllerScreen';
import {
  clearEncryptedRtmpKey,
  deleteRecordedMedia,
  listRecordedMedia,
  loadEncryptedRtmpKey,
  loadMatchConfig,
  loadNewsConfig,
  saveEncryptedRtmpKey,
  saveMatchConfig,
  saveNewsConfig,
} from './lib/secureStorage';
import { MatchConfig, NewsConfig, RecordedItem } from './types/megcam';

type AppRoute =
  | { name: 'home' }
  | { name: 'wizard' }
  | { name: 'broadcast' }
  | { name: 'news' }
  | { name: 'cleanfeed' }
  | { name: 'gallery'; highlightsOnly: boolean }
  | { name: 'settings' }
  | { name: 'remote'; initialCode?: string };

export default function App() {
  const [route, setRoute] = useState<AppRoute>(() => {
    const params = new URLSearchParams(window.location.search);
    const code = params.get('remote');
    if (code) return { name: 'remote', initialCode: code };
    return { name: 'home' };
  });

  const [config, setConfig] = useState<MatchConfig>(() => loadMatchConfig());
  const [newsConfig, setNewsConfig] = useState<NewsConfig>(() => loadNewsConfig());
  const [rtmpKey, setRtmpKey] = useState('');
  const [recordings, setRecordings] = useState<RecordedItem[]>([]);

  useEffect(() => {
    loadEncryptedRtmpKey().then(setRtmpKey);
    listRecordedMedia()
      .then(setRecordings)
      .catch(() => setRecordings([]));
  }, []);

  function updateConfig(next: MatchConfig) {
    setConfig(next);
    saveMatchConfig(next);
  }

  function updateNewsConfig(next: NewsConfig) {
    setNewsConfig(next);
    saveNewsConfig(next);
  }

  async function handleSaveRtmpKey(plain: string) {
    await saveEncryptedRtmpKey(plain);
    setRtmpKey(plain);
  }

  function handleClearRtmpKey() {
    clearEncryptedRtmpKey();
    setRtmpKey('');
  }

  async function handleDeleteMedia(id: string) {
    await deleteRecordedMedia(id);
    setRecordings((prev) => prev.filter((item) => item.id !== id));
  }

  if (route.name === 'wizard') {
    return (
      <WizardScreen
        config={config}
        rtmpKeyInitial={rtmpKey}
        onConfigChange={updateConfig}
        onSaveRtmpKey={handleSaveRtmpKey}
        onCancel={() => setRoute({ name: 'home' })}
        onFinish={() => setRoute({ name: 'broadcast' })}
      />
    );
  }

  if (route.name === 'broadcast') {
    return (
      <BroadcastScreen
        config={config}
        onConfigChange={updateConfig}
        onMediaSaved={(item) => setRecordings((prev) => [item, ...prev])}
        onExit={() => setRoute({ name: 'home' })}
      />
    );
  }

  if (route.name === 'news') {
    return (
      <NewsBroadcastScreen
        config={newsConfig}
        onConfigChange={updateNewsConfig}
        onMediaSaved={(item) => setRecordings((prev) => [item, ...prev])}
        onExit={() => setRoute({ name: 'home' })}
      />
    );
  }

  if (route.name === 'cleanfeed') {
    return <CleanFeedScreen onExit={() => setRoute({ name: 'home' })} />;
  }

  if (route.name === 'gallery') {
    return (
      <GalleryScreen
        items={recordings}
        highlightsOnly={route.highlightsOnly}
        onToggleFilter={(highlightsOnly) => setRoute({ name: 'gallery', highlightsOnly })}
        onDelete={handleDeleteMedia}
        onBack={() => setRoute({ name: 'home' })}
      />
    );
  }

  if (route.name === 'settings') {
    return (
      <SettingsScreen
        config={config}
        rtmpKeyLoaded={rtmpKey.length > 0}
        onSaveRtmpKey={handleSaveRtmpKey}
        onClearRtmpKey={handleClearRtmpKey}
        onConfigChange={updateConfig}
        onBack={() => setRoute({ name: 'home' })}
      />
    );
  }

  if (route.name === 'remote') {
    return (
      <RemoteControllerScreen
        initialCode={route.initialCode}
        onBack={() => setRoute({ name: 'home' })}
      />
    );
  }

  return (
    <HomeScreen
      config={config}
      videosCount={recordings.filter((r) => !r.isHighlight).length}
      highlightsCount={recordings.filter((r) => r.isHighlight).length}
      onNewMatch={() => setRoute({ name: 'wizard' })}
      onQuickResume={() => setRoute({ name: 'broadcast' })}
      onOpenNews={() => setRoute({ name: 'news' })}
      onOpenCleanFeed={() => setRoute({ name: 'cleanfeed' })}
      onOpenVideos={() => setRoute({ name: 'gallery', highlightsOnly: false })}
      onOpenHighlights={() => setRoute({ name: 'gallery', highlightsOnly: true })}
      onOpenRemote={() => setRoute({ name: 'remote' })}
      onOpenSettings={() => setRoute({ name: 'settings' })}
    />
  );
}
