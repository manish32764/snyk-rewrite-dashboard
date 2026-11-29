import { FilterX, Search } from 'lucide-react';
import { useEffect, useState } from 'react';
import type { BuildTool, PortfolioFilter, Severity } from '@/api/types';
import { Button } from '../atoms/Button';
import { Select, TextInput } from '../atoms/Field';
import { ProjectPicker, type PickerProject } from '../molecules/ProjectPicker';
import styles from './PortfolioFilterBar.module.css';

interface Props {
  filter: PortfolioFilter;
  projects: PickerProject[];
  onChange: (patch: Partial<PortfolioFilter>) => void;
  onClear: () => void;
  active: boolean;
}

/** One row of filters above everything they control; search is debounced so typing never stutters. */
export function PortfolioFilterBar({ filter, projects, onChange, onClear, active }: Props) {
  const [search, setSearch] = useState(filter.search ?? '');
  useEffect(() => setSearch(filter.search ?? ''), [filter.search]);
  useEffect(() => {
    const t = setTimeout(() => {
      if ((filter.search ?? '') !== search) onChange({ search: search || undefined });
    }, 300);
    return () => clearTimeout(t);
  }, [search, filter.search, onChange]);

  return (
    <div className={styles.bar}>
      <TextInput
        className={styles.search}
        icon={<Search size={15} />}
        placeholder="Search repositories…"
        value={search}
        onChange={(e) => setSearch(e.target.value)}
        aria-label="Search repositories"
      />
      <ProjectPicker projects={projects} selected={filter.projectIds ?? []} onChange={(ids) => onChange({ projectIds: ids })} />
      <Select<Severity>
        aria-label="Minimum severity"
        placeholder="Any severity"
        value={filter.minSeverity ?? ''}
        onChange={(e) => onChange({ minSeverity: (e.target.value || undefined) as Severity | undefined })}
        options={[
          { value: 'CRITICAL', label: 'Has critical' },
          { value: 'HIGH', label: 'High or worse' },
          { value: 'MEDIUM', label: 'Medium or worse' },
          { value: 'LOW', label: 'Any open issue' },
        ]}
      />
      <Select<BuildTool>
        aria-label="Build tool"
        placeholder="Any build tool"
        value={filter.buildTool ?? ''}
        onChange={(e) => onChange({ buildTool: (e.target.value || undefined) as BuildTool | undefined })}
        options={[
          { value: 'MAVEN', label: 'Maven' },
          { value: 'GRADLE', label: 'Gradle' },
        ]}
      />
      {active && (
        <Button variant="ghost" icon={<FilterX size={15} />} onClick={onClear}>
          Clear
        </Button>
      )}
    </div>
  );
}
