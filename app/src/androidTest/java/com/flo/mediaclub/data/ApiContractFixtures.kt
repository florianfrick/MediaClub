package com.flo.mediaclub.data

/**
 * Sample API responses matching docs/API.md. These are deliberately hand-written
 * server payloads (not app models) so parser and repository tests catch contract
 * drift with the backend.
 */
internal object ApiContractFixtures {
    const val CLUB_JSON = """{"id":"club-1","name":"Smoke Club","privacy":"PUBLIC"}"""

    const val CLUBS_JSON =
        """{"clubs":[{"id":"club-1","name":"Smoke Club","privacy":"PUBLIC"},{"id":"club-2","name":"Second Club","privacy":"PRIVATE"}]}"""

    const val CREATED_CLUB_JSON =
        """{"id":"club-created","name":"My Club","privacy":"PUBLIC"}"""

    const val JOINED_CLUB_JSON =
        """{"id":"club-joined","name":"Joined Club","privacy":"PRIVATE"}"""

    const val INVITE_JSON =
        """{"code":"ABC23456","link":"com.flo.mediaclub://join?code=ABC23456","expiresAt":"2026-03-08T18:00:00Z"}"""

    const val LIBRARY_JSON = """{
      "club":{"id":"club-1","name":"Smoke Club","privacy":"PUBLIC"},
      "members":[{"id":"alex","name":"Alex","status":"ACTIVE"},{"id":"maya","name":"Maya","status":"ACTIVE"}],
      "currentMemberId":"alex",
      "books":[
        {
          "id":"book-hardcover-101",
          "mediaId":"hardcover:101",
          "title":"Dune",
          "authors":["Frank Herbert"],
          "totalPages":320,
          "totalChapters":12,
          "chapterStartPages":[1,27,54],
          "audioSeconds":3600,
          "coverUrl":"https://example.com/dune.jpg",
          "releaseYear":1965,
          "mediaType":"BOOK",
          "overview":null,
          "activity":{"lastActivityAt":"2026-03-01T18:00:00Z","windowDays":7},
          "participation":{
            "alex":{
              "progress":{"method":"PAGES","current":10,"total":320},
              "completed":false,
              "hasCompletedBefore":false,
              "rating":null,
              "liked":false,
              "answers":{},
              "completionDates":[],
              "hidden":false,
              "skipped":false
            },
            "maya":{
              "progress":null,
              "completed":true,
              "hasCompletedBefore":true,
              "rating":8.5,
              "liked":true,
              "answers":{"q-club":"  Loved it  ","default-one-word-review":"Triumph"},
              "completionDates":["2026-02-20T12:00:00Z"],
              "hidden":null,
              "skipped":true
            }
          }
        },
        {
          "id":"movie-tmdb-550",
          "mediaId":"tmdb_movie:550",
          "title":"Fight Club",
          "authors":[],
          "totalPages":null,
          "totalChapters":null,
          "audioSeconds":null,
          "coverUrl":"https://image.tmdb.org/t/p/w500/fight-club.jpg",
          "releaseYear":1999,
          "mediaType":"MOVIE",
          "overview":"A movie overview.",
          "activity":{"lastActivityAt":"2026-02-25T18:00:00Z","windowDays":30},
          "participation":{}
        }
      ],
      "questions":[
        {
          "id":"default-one-word-review",
          "prompt":"Give a one word review",
          "scope":"CLUB",
          "bookId":null,
          "mediaType":null,
          "createdBy":"system",
          "createdAt":"2026-01-01T00:00:00Z",
          "updatedAt":"2026-01-01T00:00:00Z",
          "archivedAt":null,
          "default":true
        },
        {
          "id":"q-club",
          "prompt":"What did you think?",
          "scope":"CLUB",
          "bookId":null,
          "mediaType":null,
          "createdBy":"alex",
          "createdAt":"2026-02-01T00:00:00Z",
          "updatedAt":"2026-02-01T00:00:00Z",
          "archivedAt":null,
          "default":false
        },
        {
          "id":"q-media",
          "prompt":"Best scene?",
          "scope":"MEDIA_TYPE",
          "bookId":null,
          "mediaType":"MOVIE",
          "createdBy":"alex",
          "createdAt":"2026-02-02T00:00:00Z",
          "updatedAt":"2026-02-02T00:00:00Z",
          "archivedAt":null,
          "default":false
        }
      ]
    }"""

    const val MEETINGS_JSON = """{
      "club":{"id":"club-1","name":"Smoke Club","privacy":"PRIVATE"},
      "members":[{"id":"alex","name":"Alex"},{"id":"maya","name":"Maya"}],
      "currentMemberId":"alex",
      "meetings":[
        {
          "id":"meeting-1",
          "startsAt":"2026-04-01T18:00:00Z",
          "bookId":null,
          "status":"ACTIVE",
          "rsvps":{"alex":"YES","maya":"NO"},
          "createdAt":"2026-03-01T18:00:00Z",
          "updatedAt":"2026-03-01T18:00:00Z",
          "seriesId":null,
          "pickerId":null,
          "virtual":false,
          "hasTime":true
        },
        {
          "id":"meeting-series-1-20260408",
          "startsAt":"2026-04-08T18:00:00Z",
          "bookId":"book-hardcover-101",
          "status":"ACTIVE",
          "rsvps":{},
          "createdAt":"2026-03-01T18:00:00Z",
          "updatedAt":"2026-03-01T18:00:00Z",
          "seriesId":"series-1",
          "pickerId":"maya",
          "virtual":true,
          "hasTime":false
        }
      ],
      "series":[
        {
          "id":"series-1",
          "dayOfWeek":"WEDNESDAY",
          "localTime":"19:30",
          "timeZone":"America/Denver",
          "rotation":["alex","maya"],
          "createdAt":"2026-03-01T18:00:00Z",
          "updatedAt":"2026-03-01T18:00:00Z",
          "hasTime":false,
          "startDate":"2026-04-01",
          "frequency":"MONTHLY"
        }
      ]
    }"""

    const val PROPOSALS_JSON = """{
      "club":{"id":"club-1","name":"Smoke Club","privacy":"PRIVATE"},
      "members":[{"id":"alex","name":"Alex"},{"id":"maya","name":"Maya"}],
      "currentMemberId":"alex",
      "proposals":[
        {
          "id":"proposal-1",
          "kind":"DELETE_QUESTION",
          "bookId":null,
          "questionId":"q-club",
          "targetId":null,
          "outcome":"PENDING",
          "eligibleVoterIds":["alex","maya"],
          "votes":{"alex":"YES"},
          "cancelledBy":null,
          "createdBy":"alex",
          "createdAt":"2026-03-01T18:00:00Z",
          "updatedAt":"2026-03-01T18:00:00Z"
        },
        {
          "id":"proposal-2",
          "kind":"DELETE_ITEM",
          "bookId":"book-hardcover-101",
          "questionId":null,
          "targetId":null,
          "outcome":"APPROVED",
          "eligibleVoterIds":["alex"],
          "votes":{"alex":"YES"},
          "cancelledBy":null,
          "createdBy":"alex",
          "createdAt":"2026-03-02T18:00:00Z",
          "updatedAt":"2026-03-02T18:00:00Z"
        }
      ]
    }"""

    const val PERSONAL_LIBRARY_JSON = """{
      "currentMemberId":"alex",
      "items":[
        {
          "mediaId":"hardcover:101",
          "title":"Dune",
          "authors":["Frank Herbert"],
          "totalPages":320,
          "totalChapters":12,
          "chapterStartPages":[1,27,54],
          "audioSeconds":3600,
          "coverUrl":"https://example.com/dune.jpg",
          "releaseYear":1965,
          "mediaType":"BOOK",
          "overview":null,
          "genres":["Science Fiction"],
          "participation":{
            "progress":{"method":"AUDIO_POSITION","current":600,"total":3600},
            "completed":false,
            "hasCompletedBefore":false,
            "rating":null,
            "liked":false,
            "answers":{"q-club":"Loved it"},
            "completionDates":[],
            "hidden":false,
            "skipped":false
          },
          "clubRevokedAt":"2026-03-02T12:00:00Z"
        }
      ]
    }"""

    const val EMPTY_PERSONAL_LIBRARY_JSON =
        """{"currentMemberId":"alex","items":[]}"""

    const val NOTIFICATIONS_JSON = """{
      "notifications":[
        {
          "id":"notification-1",
          "clubId":"club-1",
          "clubName":"Smoke Club",
          "kind":"COMPLETED",
          "actorId":"maya",
          "actorName":"Maya",
          "bookId":"book-hardcover-101",
          "bookTitle":"Dune",
          "meetingId":null,
          "meetingStartsAt":null,
          "createdAt":"2026-03-01T18:00:00Z",
          "read":false
        }
      ],
      "unreadCount":1
    }"""

    const val READ_NOTIFICATION_JSON = """{
      "notifications":[
        {
          "id":"notification-1",
          "clubId":"club-1",
          "clubName":"Smoke Club",
          "kind":"COMPLETED",
          "actorId":"maya",
          "actorName":"Maya",
          "bookId":"book-hardcover-101",
          "bookTitle":"Dune",
          "meetingId":null,
          "meetingStartsAt":null,
          "createdAt":"2026-03-01T18:00:00Z",
          "read":true
        }
      ],
      "unreadCount":0
    }"""

    const val EMPTY_NOTIFICATIONS_JSON =
        """{"notifications":[],"unreadCount":0}"""

    const val PREFERENCES_JSON =
        """{"enabledKinds":["COMPLETED","MEETING_SCHEDULED"]}"""

    const val UPDATED_PREFERENCES_JSON =
        """{"enabledKinds":["COMPLETED","MEETING_SCHEDULED","MEMBER_JOINED"]}"""

    const val BOOK_SEARCH_JSON = """{
      "results":[
        {
          "hardcoverId":"101",
          "title":"Dune",
          "authors":["Frank Herbert"],
          "totalPages":320,
          "audioSeconds":3600,
          "coverUrl":"https://example.com/dune.jpg",
          "releaseYear":1965
        }
      ]
    }"""

    const val MEDIA_SEARCH_JSON = """{
      "results":[
        {
          "tmdbId":"1396",
          "mediaType":"TV",
          "title":"Breaking Bad",
          "overview":"A chemistry teacher.",
          "coverUrl":"https://image.tmdb.org/t/p/w500/bb.jpg",
          "releaseYear":2008
        }
      ]
    }"""

    const val PUBLIC_CLUB_JSON = """{
      "club":{"id":"club-1","name":"Public Club","privacy":"PUBLIC"},
      "members":[{"id":"alex","name":"Alex"}],
      "books":[
        {
          "id":"book-hardcover-101",
          "mediaId":"hardcover:101",
          "title":"Dune",
          "authors":["Frank Herbert"],
          "totalPages":320,
          "totalChapters":null,
          "audioSeconds":null,
          "coverUrl":null,
          "releaseYear":1965,
          "mediaType":"BOOK",
          "overview":null,
          "activity":{"lastActivityAt":"2026-03-01T18:00:00Z","windowDays":30},
          "participation":{
            "alex":{
              "progress":{"method":"PAGES","current":10,"total":320},
              "completed":false,
              "hasCompletedBefore":false,
              "rating":null,
              "liked":false,
              "answers":{},
              "completionDates":[],
              "hidden":null,
              "skipped":false
            }
          }
        }
      ],
      "questions":[{
        "id":"default-one-word-review",
        "prompt":"Give a one word review",
        "scope":"CLUB",
        "bookId":null,
        "mediaType":null,
        "createdBy":"system",
        "createdAt":"2026-01-01T00:00:00Z",
        "updatedAt":"2026-01-01T00:00:00Z",
        "archivedAt":null,
        "default":true
      }],
      "meetings":[{
        "id":"meeting-1",
        "startsAt":"2026-04-01T18:00:00Z",
        "bookId":null,
        "status":"ACTIVE",
        "rsvps":{"alex":"YES"},
        "createdAt":"2026-03-01T18:00:00Z",
        "updatedAt":"2026-03-01T18:00:00Z",
        "seriesId":null,
        "pickerId":null,
        "virtual":false,
        "hasTime":true
      }],
      "series":[{
        "id":"series-1",
        "dayOfWeek":"WEDNESDAY",
        "localTime":"19:30",
        "timeZone":"America/Denver",
        "rotation":["alex"],
        "createdAt":"2026-03-01T18:00:00Z",
        "updatedAt":"2026-03-01T18:00:00Z",
        "hasTime":true,
        "startDate":"2026-04-01",
        "frequency":"WEEKLY"
      }],
      "proposals":[{
        "id":"proposal-1",
        "kind":"DELETE_CLUB",
        "bookId":null,
        "questionId":null,
        "targetId":null,
        "outcome":"PENDING",
        "eligibleVoterIds":["alex"],
        "votes":{},
        "cancelledBy":null,
        "createdBy":"alex",
        "createdAt":"2026-03-01T18:00:00Z",
        "updatedAt":"2026-03-01T18:00:00Z"
      }]
    }"""
}
