import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createBrowserRouter, RouterProvider } from 'react-router-dom';
import { AppShell } from '@/components/templates/AppShell';
import { AnalysisPage } from '@/pages/AnalysisPage';
import { DashboardPage } from '@/pages/DashboardPage';
import { ErrorPage } from '@/pages/ErrorPage';
import { InProgressPage } from '@/pages/InProgressPage';
import { ReferenceMatrixPage } from '@/pages/ReferenceMatrixPage';
import { PackageExplorerPage } from '@/pages/PackageExplorerPage';
import { PlanPage } from '@/pages/PlanPage';
import { TrackedPlanPage } from '@/pages/TrackedPlanPage';
import { TrackedPlansPage } from '@/pages/TrackedPlansPage';
import { ProjectDetailPage } from '@/pages/ProjectDetailPage';
import { RepositoriesPage } from '@/pages/RepositoriesPage';
import { UploadsPage } from '@/pages/UploadsPage';
import { WavesPage } from '@/pages/WavesPage';
import { SimilarReposPage } from '@/pages/SimilarReposPage';
import { JarSearchPage } from '@/pages/JarSearchPage';
import { ImportPage } from '@/pages/ImportPage';

const queryClient = new QueryClient({
  defaultOptions: { queries: { staleTime: 15_000, refetchOnWindowFocus: false, retry: 1 } },
});

const router = createBrowserRouter([
  {
    element: <AppShell />,
    errorElement: <ErrorPage />,
    children: [
      {
        errorElement: <ErrorPage />,
        children: [
      { path: '/', element: <DashboardPage /> },
      { path: '/repositories', element: <RepositoriesPage /> },
      { path: '/in-progress', element: <InProgressPage /> },
      { path: '/matrix', element: <ReferenceMatrixPage /> },
      { path: '/waves', element: <WavesPage /> },
      { path: '/similar', element: <SimilarReposPage /> },
      { path: '/jars', element: <JarSearchPage /> },
      { path: '/import', element: <ImportPage /> },
      { path: '/plan', element: <PlanPage /> },
      { path: '/plans', element: <TrackedPlansPage /> },
      { path: '/plans/:id', element: <TrackedPlanPage /> },
      { path: '/projects/:id', element: <ProjectDetailPage /> },
      { path: '/analyses/:id', element: <AnalysisPage /> },
      { path: '/uploads', element: <UploadsPage /> },
      { path: '/packages', element: <PackageExplorerPage /> },
      { path: '*', element: <ErrorPage missing /> },
        ],
      },
    ],
  },
]);

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  );
}
