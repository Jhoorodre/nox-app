<script lang="ts">
  import { ICON_PATHS, type IconName } from '../lib/icons';

  interface Props {
    name: IconName;
    size?: number;
    className?: string;
    filled?: boolean;
  }

  let { name, size = 20, className = '', filled = false }: Props = $props();
</script>

<svg
  xmlns="http://www.w3.org/2000/svg"
  width={size}
  height={size}
  viewBox={name === 'nox' ? '0 0 240 240' : '0 0 24 24'}
  fill="currentColor"
  class="nox-icon {className}"
  data-icon={name}
  aria-hidden="true"
  style="flex-shrink: 0; display: block;"
>
  <path d={ICON_PATHS[name]} fill-rule={name === 'nox' || filled ? 'evenodd' : 'nonzero'} />
</svg>
