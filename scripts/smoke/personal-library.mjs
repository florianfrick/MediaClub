export default {
  name: "personal library media features and provider ratings",
  async run(h) {
    const bookSearch = await h.request("GET", "/books/search?q=Dune", { as: "alex" });
    h.expectStatus(bookSearch, 200, "search books");
    h.check(
      Array.isArray(bookSearch.body.results) && bookSearch.body.results.length > 0,
      "book search returns candidates",
    );
    const bookCandidate = bookSearch.body.results.find((r) => r.hardcoverId === "44767458") ??
      bookSearch.body.results[0];
    h.check(
      typeof bookCandidate.providerRating === "number" ||
        bookCandidate.providerRating === null,
      "book search includes providerRating field",
    );

    const mediaSearch = await h.request(
      "GET",
      "/media/search?mediaType=MOVIE&q=Fight%20Club",
      { as: "alex" },
    );
    h.expectStatus(mediaSearch, 200, "search movies");
    h.check(
      Array.isArray(mediaSearch.body.results) && mediaSearch.body.results.length > 0,
      "movie search returns candidates",
    );
    const movieCandidate = mediaSearch.body.results.find((r) => r.tmdbId === "550") ??
      mediaSearch.body.results[0];
    h.check(
      typeof movieCandidate.providerRating === "number" ||
        movieCandidate.providerRating === null,
      "movie search includes providerRating field",
    );

    h.trackMediaIfNew(`hardcover:${bookCandidate.hardcoverId}`);
    const addedBook = await h.request("POST", "/me/books", {
      as: "alex",
      body: { hardcoverId: bookCandidate.hardcoverId },
    });
    h.expectStatus(addedBook, [200, 201], "add book to personal library");
    const bookItem = addedBook.body.items.find(
      (item) => item.mediaId === `hardcover:${bookCandidate.hardcoverId}`,
    );
    h.check(Boolean(bookItem), "added book appears in personal library");
    h.check(Boolean(bookItem.participation.progress), "added book starts tracked progress");
    h.check(typeof bookItem.createdAt === "string", "personal item includes createdAt");

    const bookMediaId = bookItem.mediaId;
    const encoded = encodeURIComponent(bookMediaId);
    const skipped = await h.request("PUT", `/me/items/${encoded}/skipped`, {
      as: "alex",
      body: { skipped: true },
    });
    h.expectStatus(skipped, 200, "mark personal book as intending to skip");
    const afterSkip = skipped.body.items.find((item) => item.mediaId === bookMediaId);
    h.check(afterSkip.participation.skipped === true, "skip flag persisted");

    const total = bookItem.participation.progress.total ?? 100;
    const current = Math.max(1, Math.min(total - 1, Math.floor(total / 4)));
    const progressed = await h.request("PUT", `/me/items/${encoded}/progress`, {
      as: "alex",
      body: { method: "PAGES", current, total },
    });
    h.expectStatus(progressed, 200, "update personal book progress");
    const afterProgress = progressed.body.items.find((item) => item.mediaId === bookMediaId);
    h.check(afterProgress.participation.progress.current === current, "progress persisted");
    h.check(afterProgress.participation.skipped === false, "progress clears skip");
    h.check(
      typeof afterProgress.participation.lastReadingActivityAt === "string",
      "progress records reading activity",
    );

    const earlyRating = await h.request("PUT", `/me/items/${encoded}/rating`, {
      as: "alex",
      body: { rating: 9.0 },
    });
    h.expectStatus(earlyRating, 409, "incomplete personal item cannot be rated");

    const completed = await h.request("POST", `/me/items/${encoded}/complete`, {
      as: "alex",
    });
    h.expectStatus(completed, 200, "complete personal book");
    const rated = await h.request("PUT", `/me/items/${encoded}/rating`, {
      as: "alex",
      body: { rating: 9.0 },
    });
    h.expectStatus(rated, 200, "rate completed personal book");
    const liked = await h.request("PUT", `/me/items/${encoded}/liked`, {
      as: "alex",
      body: { liked: true },
    });
    h.expectStatus(liked, 200, "like completed personal book");
    const hidden = await h.request("PUT", `/me/items/${encoded}/hidden`, {
      as: "alex",
      body: { hidden: true },
    });
    h.expectStatus(hidden, 200, "hide personal book from activity");
    const finalBook = hidden.body.items.find((item) => item.mediaId === bookMediaId);
    h.check(finalBook.participation.completed === true, "completion persisted");
    h.check(finalBook.participation.rating === 9.0, "rating persisted");
    h.check(finalBook.participation.liked === true, "like persisted");
    h.check(finalBook.participation.hidden === true, "hidden flag persisted");
    h.check("providerRating" in finalBook, "personal item exposes providerRating");

    h.trackMediaIfNew(`tmdb_movie:${movieCandidate.tmdbId}`);
    const addedMovie = await h.request("POST", "/me/media", {
      as: "bob",
      body: { mediaType: "MOVIE", tmdbId: movieCandidate.tmdbId },
    });
    h.expectStatus(addedMovie, [200, 201], "add movie to personal library");
    const movieItem = addedMovie.body.items.find(
      (item) => item.mediaId === `tmdb_movie:${movieCandidate.tmdbId}`,
    );
    h.check(Boolean(movieItem), "added movie appears in bob personal library");
    h.check(movieItem.mediaType === "MOVIE", "personal movie has movie media type");
    const personalBeforeMovie = await h.request("GET", "/me/library", { as: "bob" });
    h.expectStatus(personalBeforeMovie, 200, "load bob personal library");
    h.check(
      Array.isArray(personalBeforeMovie.body.items),
      "personal library returns items list",
    );

    const deleted = await h.request("POST", `/me/items/${encoded}/revoke`, {
      as: "alex",
      body: { scope: "PERSONAL" },
    });
    h.expectStatus(deleted, 200, "delete personal book");
    h.check(
      !deleted.body.items.some((item) => item.mediaId === bookMediaId),
      "deleted personal item is gone",
    );
    const cleared = await h.request("POST", "/me/clear", {
      as: "bob",
      body: { scope: "PERSONAL" },
    });
    h.expectStatus(cleared, 200, "clear bob personal library");
    h.check(cleared.body.items.length === 0, "clear removes personal items");
  },
};
