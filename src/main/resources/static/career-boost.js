(() => {
  const songs = [
    {title: 'Apna Time Aayega — Gully Boy', artist: 'Zee Music Company', id: 'jFGKJBPFdUA'},
    {title: 'Ziddi Dil — Mary Kom', artist: 'Zee Music Company', id: 'puKD3nkB1h4'},
    {title: 'Azadi — Gully Boy', artist: 'Zee Music Company', id: '4nCshJBODT4'},
    {title: 'Dangal — Title Track', artist: 'Zee Music Company', id: 'jMfvlh0tjyo'},
    {title: 'Chak De India — Title Song', artist: 'YRF', id: 'wvjbCSYmVNM'},
    {title: 'Sultan — Title Song', artist: 'YRF', id: 'abiL84EAWSY'},
  ];

  const section = document.querySelector('#career-boost');
  if (!section) return;

  const select = section.querySelector('#career-boost-track');
  const playButton = section.querySelector('#career-boost-play');
  const pauseButton = section.querySelector('#career-boost-pause');
  const status = section.querySelector('#career-boost-status');
  const playerWrap = section.querySelector('#career-boost-player');
  if (!select || !playButton || !pauseButton || !status || !playerWrap) return;

  songs.forEach((song, index) => select.add(new Option(`${song.title} · ${song.artist}`, String(index))));

  let player;
  let playerReady = false;
  let apiPromise;
  let selected = Number(select.value) || 0;

  function loadApi() {
    if (window.YT?.Player) return Promise.resolve();
    if (apiPromise) return apiPromise;
    apiPromise = new Promise((resolve, reject) => {
      const previous = window.onYouTubeIframeAPIReady;
      window.onYouTubeIframeAPIReady = () => {
        if (typeof previous === 'function') previous();
        resolve();
      };
      const script = document.createElement('script');
      script.src = 'https://www.youtube.com/iframe_api';
      script.onerror = () => reject(new Error('YouTube could not load. Check your connection and try again.'));
      document.head.append(script);
    });
    return apiPromise;
  }

  function showError(code) {
    playButton.disabled = false;
    playerWrap.hidden = false;
    if (code === 101 || code === 150) {
      status.textContent = 'YouTube does not allow this video to play inside JobPilot. Choose another track.';
    } else if (code === 100) {
      status.textContent = 'This video is unavailable on YouTube. Choose another track.';
    } else {
      status.textContent = 'YouTube could not play this video. Choose another track or try again.';
    }
  }

  function createPlayer() {
    const width = Math.max(200, Math.min(480, Math.floor(playerWrap.getBoundingClientRect().width)));
    const height = Math.max(200, Math.round(width * 9 / 16));
    playerWrap.hidden = false;
    player = new YT.Player('career-boost-player-frame', {
      width: String(width),
      height: String(height),
      videoId: songs[selected].id,
      playerVars: {autoplay: 1, controls: 1, enablejsapi: 1, playsinline: 1, rel: 0, origin: location.origin},
      events: {
        onReady: event => {
          playerReady = true;
          playButton.disabled = false;
          pauseButton.disabled = false;
          event.target.loadVideoById(songs[selected].id);
          status.textContent = `Starting ${songs[selected].title} inside JobPilot. If playback is blocked, press Play in the YouTube player.`;
        },
        onError: event => showError(event.data),
        onAutoplayBlocked: () => {
          status.textContent = `Autoplay was blocked. Press Play in the embedded player for ${songs[selected].title}.`;
        },
        onStateChange: event => {
          if (event.data === YT.PlayerState.PLAYING) {
            pauseButton.textContent = 'Pause';
            status.textContent = `Playing: ${songs[selected].title}`;
          } else if (event.data === YT.PlayerState.PAUSED) {
            pauseButton.textContent = 'Resume';
            status.textContent = `Paused: ${songs[selected].title}`;
          } else if (event.data === YT.PlayerState.ENDED) {
            pauseButton.textContent = 'Replay';
            status.textContent = `Finished: ${songs[selected].title}`;
          }
        },
      },
    });
  }

  async function playSelected() {
    if (player && playerReady) {
      player.loadVideoById(songs[selected].id);
      return;
    }
    playButton.disabled = true;
    status.textContent = `Loading ${songs[selected].title} inside JobPilot…`;
    try {
      await loadApi();
      if (!player) createPlayer();
      else player.loadVideoById(songs[selected].id);
    } catch (error) {
      playButton.disabled = false;
      playerWrap.hidden = true;
      status.textContent = `${error.message} Music stays in JobPilot; no external tab was opened.`;
    }
  }

  select.addEventListener('change', () => {
    selected = Number(select.value) || 0;
    status.textContent = player
      ? `Switching to ${songs[selected].title} inside JobPilot…`
      : `${songs[selected].title} selected. Press Play to start it inside JobPilot.`;
    if (playerReady) player.loadVideoById(songs[selected].id);
  });
  playButton.addEventListener('click', playSelected);
  pauseButton.addEventListener('click', () => {
    if (!player) return;
    if (player.getPlayerState() === YT.PlayerState.PLAYING) player.pauseVideo();
    else player.playVideo();
  });
  pauseButton.disabled = true;
})();
