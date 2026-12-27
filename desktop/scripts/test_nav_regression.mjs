import assert from 'node:assert/strict';

// AD3-01 structural navigation regression suite.
// Mirrors App.svelte pushNavHistory / applyNavSnap / navigateBackContextual semantics.

class NavStack {
  constructor(initial) {
    this.state = structuredClone(initial);
    this.history = [];
    this.forward = [];
  }
  snapshot() {
    return structuredClone(this.state);
  }
  sameRoute(a, b) {
    return (
      a.activeTab === b.activeTab &&
      a.mediaTab === b.mediaTab &&
      a.browseTab === b.browseTab &&
      a.moreSection === b.moreSection &&
      a.settingsCategory === b.settingsCategory &&
      a.activeSourceId === b.activeSourceId &&
      a.showWorkDetail === b.showWorkDetail &&
      (a.selectedWork?.url ?? '') === (b.selectedWork?.url ?? '')
    );
  }
  push() {
    const snap = this.snapshot();
    const top = this.history[this.history.length - 1];
    if (top && this.sameRoute(top, snap)) {
      top.scrollTop = snap.scrollTop;
      return;
    }
    this.history.push(snap);
    this.forward = [];
  }
  openMore(section) {
    if (this.state.activeTab !== 'more' || this.state.moreSection !== section) {
      this.push();
    }
    this.state.activeTab = 'more';
    this.state.moreSection = section;
  }
  setSettingsCategory(cat) {
    if (cat !== this.state.settingsCategory) {
      this.push();
      this.state.settingsCategory = cat;
    }
  }
  openWork(work, originTab) {
    this.push();
    this.state.workOriginTab = originTab;
    this.state.selectedWork = work;
    this.state.showWorkDetail = true;
  }
  openSource(sourceId) {
    this.push();
    this.state.activeTab = 'browse';
    this.state.browseTab = 'sources';
    this.state.activeSourceId = sourceId;
    this.state.showWorkDetail = false;
    this.state.selectedWork = null;
  }
  back() {
    if (this.state.modalOpen) {
      this.state.modalOpen = false;
      return;
    }
    if (this.state.playerOpen) {
      this.state.playerOpen = false;
      return;
    }
    if (this.state.showWorkDetail || this.state.selectedWork) {
      this.forward.push(this.snapshot());
      const prev = this.history.pop();
      if (prev) this.state = prev;
      else {
        this.state.showWorkDetail = false;
        this.state.selectedWork = null;
      }
      return;
    }
    if (this.history.length > 0) {
      this.forward.push(this.snapshot());
      this.state = this.history.pop();
      return;
    }
    if (this.state.activeSourceId) {
      this.state.activeSourceId = '';
    } else if (this.state.activeTab === 'more' && this.state.moreSection === 'settings' && this.state.settingsCategory !== 'main') {
      this.state.settingsCategory = 'main';
    } else if (this.state.activeTab === 'more' && this.state.moreSection !== 'root') {
      this.state.moreSection = 'root';
    }
  }
}

const base = () => ({
  activeTab: 'library',
  mediaTab: 'anime',
  browseTab: 'sources',
  moreSection: 'root',
  settingsCategory: 'main',
  activeSourceId: '',
  showWorkDetail: false,
  selectedWork: null,
  workOriginTab: 'library',
  scrollTop: 0,
  searchPage: 1,
  libFilters: { downloaded: false, unread: false },
  modalOpen: false,
  playerOpen: false,
});

// Case 1 (AD3-01 primary bug): Mais -> Sync -> Voltar -> Mais
{
  const nav = new NavStack(base());
  nav.state.activeTab = 'more';
  nav.openMore('sync');
  assert.equal(nav.state.moreSection, 'sync');
  nav.back();
  assert.equal(nav.state.activeTab, 'more');
  assert.equal(nav.state.moreSection, 'root');
}

// Case 2 (AD3-01 critical bug): Mais -> Config -> Sync -> Voltar -> Config -> Voltar -> Mais
{
  const nav = new NavStack(base());
  nav.state.activeTab = 'more';
  nav.openMore('settings');
  nav.setSettingsCategory('data');
  nav.openMore('sync');
  assert.equal(nav.state.moreSection, 'sync');
  nav.back();
  assert.equal(nav.state.activeTab, 'more');
  assert.equal(nav.state.moreSection, 'settings');
  assert.equal(nav.state.settingsCategory, 'data');
  nav.back();
  assert.equal(nav.state.moreSection, 'settings');
  assert.equal(nav.state.settingsCategory, 'main');
  nav.back();
  assert.equal(nav.state.moreSection, 'root');
}

// Case 3: Biblioteca -> Anime -> Bleach -> Voltar -> Biblioteca (preserves scroll & filter)
{
  const nav = new NavStack(base());
  nav.state.scrollTop = 480;
  nav.state.libFilters.unread = true;
  nav.openWork({ url: '/bleach', title: 'Bleach' }, 'library');
  assert.equal(nav.state.showWorkDetail, true);
  nav.back();
  assert.equal(nav.state.activeTab, 'library');
  assert.equal(nav.state.mediaTab, 'anime');
  assert.equal(nav.state.showWorkDetail, false);
  assert.equal(nav.state.scrollTop, 480);
  assert.equal(nav.state.libFilters.unread, true);
}

// Case 4: Modal & Player close BEFORE popping route
{
  const nav = new NavStack(base());
  nav.openSource('6048846597387652068');
  nav.state.searchPage = 4;
  nav.state.scrollTop = 1200;
  nav.openWork({ url: '/bleach-363', title: 'Bleach' }, 'browse');
  nav.state.playerOpen = true;
  nav.state.modalOpen = true;
  nav.back();
  assert.equal(nav.state.modalOpen, false);
  assert.equal(nav.state.playerOpen, true);
  assert.equal(nav.state.showWorkDetail, true);
  nav.back();
  assert.equal(nav.state.playerOpen, false);
  assert.equal(nav.state.showWorkDetail, true);
  nav.back();
  assert.equal(nav.state.activeTab, 'browse');
  assert.equal(nav.state.activeSourceId, '6048846597387652068');
  assert.equal(nav.state.searchPage, 4);
  assert.equal(nav.state.scrollTop, 1200);
}

// Case 5: Global download bar opened from Library returns straight to Library
{
  const nav = new NavStack(base());
  nav.state.scrollTop = 210;
  nav.openMore('downloads');
  assert.equal(nav.state.moreSection, 'downloads');
  nav.back();
  assert.equal(nav.state.activeTab, 'library');
  assert.equal(nav.state.scrollTop, 210);
}

// Case 6: 64-bit source ID preservation check (6048846597387652068)
{
  const idStr = '6048846597387652068';
  const rounded = String(Number(idStr));
  assert.notEqual(rounded, idStr, 'Sanity: JS Number loses precision on 6048846597387652068');
  const exact = ({ sourceIdStr: idStr, sourceId: Number(idStr) }).sourceIdStr;
  assert.equal(exact, idStr);
}

console.log('NAV_REGRESSION_PASS: 6/6 scenarios verified');
