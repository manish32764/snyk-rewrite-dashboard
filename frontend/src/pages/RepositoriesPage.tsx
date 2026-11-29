import { GitCompareArrows, Hourglass } from 'lucide-react';
import { useEffect, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { Button } from '@/components/atoms/Button';
import { Card } from '@/components/atoms/Card';
import { PortfolioFilterBar } from '@/components/organisms/PortfolioFilterBar';
import { ProjectTable } from '@/components/organisms/ProjectTable';
import { PageLayout } from '@/components/templates/PageLayout';
import { useInProgressMarks, usePortfolioProjects, useProjectDirectory } from '@/hooks/queries';
import { usePortfolioFilter } from '@/hooks/usePortfolioFilter';
import { useUrlParam } from '@/hooks/useUrlParam';
import { rememberRepositoriesSearch } from '@/hooks/useRepositoriesLink';

const PAGE_SIZE = 25;

/** Every repository, searchable and sortable. Select several to analyse them together on the Overview. */
export function RepositoriesPage() {
  const navigate = useNavigate();
  const { search } = useLocation();
  useEffect(() => {
    rememberRepositoriesSearch(search);
  }, [search]);
  const { filter, update, clear, active } = usePortfolioFilter();
  const [sort, setSort] = useUrlParam<string>('sort', 'risk');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<Set<number>>(new Set());
  const projects = usePortfolioProjects(filter, sort, page, PAGE_SIZE);
  const directory = useProjectDirectory();
  const working = useInProgressMarks().data?.length ?? 0;

  const toggle = (id: number) =>
    setSelected((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });

  return (
    <PageLayout trail={[{ label: 'Repositories' }]} title="Repositories"
      description="Highest risk first. Click a row to open its fix plan; use the play button to mark it in progress."
      actions={
        <Link to="/in-progress">
          <Button icon={<Hourglass size={15} />}>In progress ({working})</Button>
        </Link>
      }
    >
      <PortfolioFilterBar
        filter={filter}
        projects={directory.data ?? []}
        onChange={(patch) => {
          setPage(0);
          update(patch);
        }}
        onClear={() => {
          setPage(0);
          clear();
        }}
        active={active}
      />
      <Card
        title={projects.data ? `${projects.data.total} repositories` : 'Repositories'}
        subtitle="Tick repositories to see their combined risk on the Overview"
        padded={false}
        actions={
          selected.size > 0 && (
            <>
              <Button variant="ghost" onClick={() => setSelected(new Set())}>
                Clear selection
              </Button>
              <Button variant="primary" icon={<GitCompareArrows size={15} />} onClick={() => navigate(`/?projects=${[...selected].join(',')}`)}>
                View {selected.size} together
              </Button>
            </>
          )
        }
      >
        <ProjectTable
          data={projects.data}
          loading={projects.isLoading}
          sort={sort}
          onSort={(k) => {
            setSort(k);
            setPage(0);
          }}
          onPage={setPage}
          selected={selected}
          onToggle={toggle}
        />
      </Card>
    </PageLayout>
  );
}
