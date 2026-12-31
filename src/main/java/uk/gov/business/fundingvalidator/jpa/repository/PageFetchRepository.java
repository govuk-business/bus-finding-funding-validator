package uk.gov.business.fundingvalidator.jpa.repository;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import uk.gov.business.fundingvalidator.jpa.PageFetchEntity;

public interface PageFetchRepository extends JpaRepository<PageFetchEntity, UUID> {

    /**
     * Removes the copies of pages fetched at or before a time, except those of a draft's pages and the latest copy of
     * each page of a published scheme. How long a draft's copies are kept is not agreed yet, so they are kept until it
     * is. The latest copy of a published scheme's page is kept to compare the next one with, even if the page has not
     * been read since. The copies an open proposal was made from are kept too, to compare the page with if it changes
     * again, and so are those of a changed page that is still to be looked at. The schemes are those in the latest run through their pages. The rest of each record is kept, with the page's
     * fingerprint.
     *
     * @return how many copies were removed
     */
    @Transactional
    @Modifying
    @Query(nativeQuery = true, value = """
            update page_fetches set copy = null, copy_removed_at = now()
            where copy is not null and fetched_at <= :time
            and not exists (
              select 1 from checks
              where checks.page_fetch_id = page_fetches.id
              and checks.draft_id is not null and checks.state = 'ready-for-review')
            and not exists (
              select 1 from proposed_changes change
              where change.state = 'waiting-for-review'
              and page_fetches.id in (change.page_fetch_id, change.compared_with_id))
            and not exists (
              select 1 from reading_run_pages page
              where page.page_fetch_id = page_fetches.id
              and page.result = 'changed' and page.proposed_at is null)
            and not exists (
              select 1 from reading_run_pages page
              where page.compared_with_id = page_fetches.id
              and page.result = 'changed' and page.proposed_at is null)
            and not exists (
              select 1 from reading_run_pages page
              where page.page_fetch_id = page_fetches.id
              and page.finished_at is not null and page.problem is null
              and page.result is distinct from 'gone'
              and page.address in (
                select latest.address from reading_run_pages latest
                where latest.run_id = (select id from reading_runs order by started_at desc limit 1))
              and not exists (
                select 1 from reading_run_pages newer
                where newer.address = page.address and newer.finished_at > page.finished_at
                and newer.problem is null and newer.result is distinct from 'gone'))""")
    int removeCopiesFetchedBy(Instant time);
}
