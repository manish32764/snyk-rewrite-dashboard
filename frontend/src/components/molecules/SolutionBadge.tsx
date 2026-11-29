import type { SolutionType } from '@/api/types';
import { Badge, type BadgeTone } from '../atoms/Badge';

const LABEL: Record<SolutionType, { text: string; tone: BadgeTone; hint: string }> = {
  SPRING_BOOT: { text: 'Spring Boot', tone: 'ok', hint: 'One Spring Boot bump moves every jar Boot manages' },
  BOOT_PROPERTY: { text: 'Boot override', tone: 'neutral', hint: 'Patch one Boot-managed library via its Boot property' },
  RELEASE_TRAIN: { text: 'Release train', tone: 'ok', hint: 'A family of jars released together moves to one version' },
  DIRECT: { text: 'Direct upgrade', tone: 'neutral', hint: 'A dependency the repository declares itself' },
  PARENT_UPGRADE: { text: 'Via parent', tone: 'ok', hint: 'Upgrading the direct dependency brings fixed transitive jars' },
  VERSION_PIN: { text: 'Pin · last resort', tone: 'warn', hint: 'No parent release fixes it yet: pin the version in dependencyManagement' },
  JAVA_MIGRATION: { text: 'Java migration', tone: 'brand', hint: 'Needs a newer Java: done together with the upgrades it unlocks' },
};

/** What kind of change a solution is - the words carry the meaning, colour only reinforces it. */
export function SolutionBadge({ type }: { type: SolutionType | null }) {
  if (!type) return null;
  const l = LABEL[type];
  return (
    <Badge tone={l.tone} title={l.hint}>
      {l.text}
    </Badge>
  );
}
