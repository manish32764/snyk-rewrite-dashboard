import { PackageSearch, Search } from 'lucide-react';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { TextInput } from '@/components/atoms/Field';
import { EmptyState } from '@/components/molecules/EmptyState';
import { UpgradeImpactPanel } from '@/components/organisms/UpgradeImpactPanel';
import { VersionExplorer } from '@/components/organisms/VersionExplorer';
import { PageLayout } from '@/components/templates/PageLayout';
import { usePackageImpact, useVersionCandidates } from '@/hooks/queries';
import styles from './PackageExplorerPage.module.css';

/**
 * Look up any Maven coordinate: how vulnerable is group:artifact@version, and which newer version gives the best
 * net gain. Packages are identified by Package URL (pkg:maven/group/artifact@version), which Snyk and OSV share.
 */
export function PackageExplorerPage() {
  const [params, setParams] = useSearchParams();
  const name = params.get('name') ?? '';
  const from = params.get('from') ?? '';
  const to = params.get('to') ?? '';
  const [draft, setDraft] = useState({ name, from, to });

  const ready = /^[\w.-]+:[\w.-]+$/.test(name) && Boolean(from);
  const versions = useVersionCandidates(name, from, ready);
  const impact = usePackageImpact(name, from, to, ready && Boolean(to));

  const submit = () => {
    const next = new URLSearchParams();
    if (draft.name) next.set('name', draft.name.trim());
    if (draft.from) next.set('from', draft.from.trim());
    if (draft.to) next.set('to', draft.to.trim());
    setParams(next);
  };

  return (
    <PageLayout trail={[{ label: 'Package explorer' }]} title="Package explorer" description="Vulnerability net gain or loss between any two versions of a Maven package.">
      <Card>
        <form
          className={styles.form}
          onSubmit={(e) => {
            e.preventDefault();
            submit();
          }}
        >
          <TextInput icon={<PackageSearch size={15} />} placeholder="groupId:artifactId" value={draft.name} onChange={(e) => setDraft({ ...draft, name: e.target.value })} />
          <TextInput placeholder="current version" value={draft.from} onChange={(e) => setDraft({ ...draft, from: e.target.value })} />
          <TextInput placeholder="target version (optional)" value={draft.to} onChange={(e) => setDraft({ ...draft, to: e.target.value })} />
          <Button type="submit" variant="primary" icon={<Search size={15} />}>
            Compare
          </Button>
        </form>
      </Card>
      {!ready ? (
        <Card>
          <EmptyState icon={<PackageSearch size={22} />} title="Enter a package and its current version" body="Example: com.fasterxml.jackson.core:jackson-databind and 2.13.5" />
        </Card>
      ) : (
        <>
          {to && (
            <Card title="Net impact" subtitle={`${name}: ${from} → ${to}`}>
              <UpgradeImpactPanel impact={impact.data} loading={impact.isLoading} />
            </Card>
          )}
          <Card title="Newer releases" subtitle="Click a version to compare it in detail" padded={false}>
            <VersionExplorer
              rows={versions.data}
              loading={versions.isLoading}
              onPick={(v) => {
                setDraft({ ...draft, to: v });
                const next = new URLSearchParams(params);
                next.set('to', v);
                setParams(next);
              }}
            />
          </Card>
        </>
      )}
    </PageLayout>
  );
}
