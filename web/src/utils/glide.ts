import type { ObjectDirective } from 'vue'

// Keep one highlight in the track. It follows the actual label widths, even after
// font loading, a permissions change or switching to the compact navigation.
const observers = new WeakMap<HTMLElement, ResizeObserver>()
function place(track: HTMLElement) {
  const active = track.querySelector<HTMLElement>(':scope > .active, :scope > [aria-pressed=true]')
  if (!active?.offsetWidth) {
    delete track.dataset.ready
    return
  }
  track.style.setProperty('--x', active.offsetLeft + 'px')
  track.style.setProperty('--y', active.offsetTop + 'px')
  track.style.setProperty('--w', active.offsetWidth + 'px')
  track.style.setProperty('--h', active.offsetHeight + 'px')
  track.dataset.ready = ''
}

export const vGlide: ObjectDirective<HTMLElement> = {
  mounted(track) {
    const observer = new ResizeObserver(() => place(track))
    observers.set(track, observer)
    observer.observe(track)
    place(track)
  },
  updated: place,
  unmounted(track) {
    observers.get(track)?.disconnect()
    observers.delete(track)
  },
}
