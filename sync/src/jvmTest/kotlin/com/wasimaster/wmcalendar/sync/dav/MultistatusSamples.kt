package com.wasimaster.wmcalendar.sync.dav

/**
 * The multistatus answers the CalDAV tests hand to [Dav], written out: the fake servers'
 * answers built with concrete values, and the bodies the bug tests give as they are. For
 * comparing the XML reader here with the DOM parser it replaced.
 */
internal object MultistatusSamples {
    private const val ICS = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Nextcloud//EN\r\nBEGIN:VEVENT\r\nUID:a\r\nDTSTAMP:20261101T000000Z\r\nDTSTART;VALUE=DATE:20261201\r\nSUMMARY:Dentist & <co>\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")

    // CalDavTest's FakeDav.
    private fun fake(body: String) = "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:cal=\"urn:ietf:params:xml:ns:caldav\" xmlns:cs=\"http://calendarserver.org/ns/\" xmlns:x1=\"http://apple.com/ns/ical/\">$body</d:multistatus>"
    private fun fakeOk(href: String, props: String) = "<d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"

    // CalDavBugTest's QuirkyDav.
    private fun quirky(body: String) = "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\" xmlns:C=\"urn:ietf:params:xml:ns:caldav\">$body</D:multistatus>"
    private fun quirkyOk(href: String, props: String) = "<D:response><D:href>$href</D:href><D:propstat><D:prop>$props</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"

    // CalDavSimTest's SimDav.
    private fun sim(body: String) = "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:cal=\"urn:ietf:params:xml:ns:caldav\">$body</d:multistatus>"
    private fun simOk(href: String, props: String) = "<d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    private fun simGone(href: String) = "<d:response><d:href>$href</d:href><d:status>HTTP/1.1 404 Not Found</d:status></d:response>"

    private const val HOME = "/remote.php/dav/calendars/ana/"
    private const val CAL = "${HOME}personal/"

    val all: List<String> = listOf(
        // FakeDav: principal, home set, the home's listing, a calendar's listing, sync-collection, multiget.
        fake(fakeOk("/remote.php/dav/", "<d:current-user-principal><d:href>/remote.php/dav/principals/users/ana/</d:href></d:current-user-principal>")),
        fake(fakeOk("/remote.php/dav/principals/users/ana/", "<cal:calendar-home-set><d:href>$HOME</d:href></cal:calendar-home-set>")),
        fake(
            fakeOk(HOME, "<d:resourcetype><d:collection/></d:resourcetype>") +
                fakeOk(CAL, "<d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:displayname>Personal</d:displayname><x1:calendar-color>#0082C9FF</x1:calendar-color><cal:supported-calendar-component-set><cal:comp name=\"VEVENT\"/></cal:supported-calendar-component-set><d:current-user-privilege-set><d:privilege><d:write/></d:privilege></d:current-user-privilege-set>") +
                fakeOk("${HOME}tasks/", "<d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:displayname>Tasks</d:displayname><cal:supported-calendar-component-set><cal:comp name=\"VTODO\"/></cal:supported-calendar-component-set>") +
                fakeOk("${HOME}inbox/", "<d:resourcetype><d:collection/><cal:schedule-inbox/></d:resourcetype>"),
        ),
        fake(fakeOk(CAL, "<d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:sync-token>http://sabre.io/ns/sync/3</d:sync-token>") +
            fakeOk("${CAL}a.ics", "<d:getetag>\"1\"</d:getetag><d:resourcetype/>") + fakeOk("${CAL}b.ics", "<d:getetag>\"2\"</d:getetag><d:resourcetype/>")),
        fake(fakeOk("${CAL}a.ics", "<d:getetag>\"2\"</d:getetag>") +
            "<d:response><d:href>${CAL}b.ics</d:href><d:status>HTTP/1.1 404 Not Found</d:status></d:response>" +
            "<d:sync-token>http://sabre.io/ns/sync/5</d:sync-token>"),
        fake(fakeOk("${CAL}a.ics", "<d:getetag>\"2\"</d:getetag><cal:calendar-data>${esc(ICS)}</cal:calendar-data>")),
        fake(""),

        // QuirkyDav: depth 0, listing with and without ETags and tokens, sync-collection, multiget, weak ETags.
        quirky(quirkyOk("/cal/", "<D:sync-token>tok-4</D:sync-token>")),
        quirky(quirkyOk("/cal/", "<D:resourcetype><D:collection/><C:calendar/></D:resourcetype><D:sync-token>tok-4</D:sync-token>") +
            quirkyOk("/cal/a.ics", "<D:getetag>\"1\"</D:getetag><D:resourcetype/>") + quirkyOk("/cal/c.ics", "<D:getetag>W/\"2\"</D:getetag><D:resourcetype/>")),
        quirky(quirkyOk("/cal/", "<D:resourcetype><D:collection/><C:calendar/></D:resourcetype>") + quirkyOk("/cal/a.ics", "<D:resourcetype/>")),
        quirky(quirkyOk("/cal/a.ics", "<D:getetag>\"3\"</D:getetag>") +
            "<D:response><D:href>/cal/b.ics</D:href><D:status>HTTP/1.1 404 Not Found</D:status></D:response><D:sync-token>tok-7</D:sync-token>"),
        quirky(quirkyOk("/cal/a.ics", "<D:getetag>\"1\"</D:getetag><C:calendar-data>${esc(ICS)}</C:calendar-data>") + quirkyOk("/cal/b.ics", "<C:calendar-data>${esc(ICS)}</C:calendar-data>")),

        // CalDavBugTest's bodies, as written.
        """<multistatus xmlns="DAV:"><response><href>/cal/a%20b.ics</href><propstat><prop><getetag>"1"</getetag></prop><status>HTTP/1.1 200 OK</status></propstat><propstat><prop><displayname/></prop><status>HTTP/1.1 404 Not Found</status></propstat></response><sync-token>t9</sync-token></multistatus>""",
        """<D:multistatus xmlns:D="DAV:"><D:response><D:href>https://h.example/cal/a%20b.ics</D:href><D:propstat><D:prop><D:displayname/></D:prop><D:status>HTTP/1.1 404 Not Found</D:status></D:propstat><D:propstat><D:prop><D:getetag>"1"</D:getetag></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response><D:sync-token>t9</D:sync-token></D:multistatus>""",
        """<x:multistatus xmlns:x="DAV:" xmlns:d="urn:not-dav"><x:response><x:href> /cal/a%20b.ics </x:href><x:propstat><x:prop><x:getetag>"1"</x:getetag><d:getetag>wrong</d:getetag></x:prop><x:status>HTTP/1.1 200 OK</x:status></x:propstat></x:response><x:sync-token>t9</x:sync-token></x:multistatus>""",
        """<d:multistatus xmlns:d="DAV:"><d:response><d:href>/cal/</d:href><d:propstat><d:prop><d:sync-token>real</d:sync-token></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>""" +
            """<d:response><d:href>/cal/a.ics</d:href><d:propstat><d:prop><d:sync-token/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response></d:multistatus>""",
        """<d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:a="http://apple.com/ns/ical/"><d:response><d:href>/home/work/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>Work</d:displayname><a:calendar-color>#zzzzzz</a:calendar-color></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""",
        // A DOCTYPE with an outside entity: both readers refuse it.
        """<?xml version="1.0"?><!DOCTYPE m [<!ENTITY x SYSTEM "file:///tmp/xxe.txt">]><d:multistatus xmlns:d="DAV:"><d:response><d:href>/cal/&x;</d:href><d:propstat><d:prop><d:displayname>&x;</d:displayname></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""",
        // One of the fuzz test's unmutated bodies.
        "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\">" +
            "<d:response><d:href>/cal/e0%20x.ics</d:href><d:propstat><d:prop><d:getetag>\"0\"</d:getetag><c:calendar-data>BEGIN:VCALENDAR</c:calendar-data></d:prop><d:status>HTTP/1.1 200 X</d:status></d:propstat></d:response>" +
            "<d:response><d:href>/cal/e1%20x.ics</d:href><d:propstat><d:prop><d:getetag>\"1\"</d:getetag><c:calendar-data>BEGIN:VCALENDAR</c:calendar-data></d:prop><d:status>HTTP/1.1 403 X</d:status></d:propstat></d:response>" +
            "<d:sync-token>t5</d:sync-token></d:multistatus>",

        // SimDav: listing, sync-collection cut short with 507 and a line twice, calendar-query, multiget with one gone, the 403 error body.
        sim(simOk("/dav/c0/", "<d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:sync-token>https://dav.example.com/sync/9</d:sync-token>") +
            simOk("/dav/c0/r1.ics", "<d:getetag>\"1\"</d:getetag><d:resourcetype/>")),
        sim(simOk("/dav/c0/r1.ics", "<d:getetag>\"1\"</d:getetag>") + simGone("/dav/c0/r2.ics") + simOk("/dav/c0/r1.ics", "<d:getetag>\"1\"</d:getetag>") +
            "<d:response><d:href>/dav/c0/</d:href><d:status>HTTP/1.1 507 Insufficient Storage</d:status></d:response>" +
            "<d:sync-token>https://dav.example.com/sync/6</d:sync-token>"),
        sim(simOk("/dav/c1/r3.ics", "<d:getetag>\"4\"</d:getetag>")),
        sim(simOk("/dav/c0/r1.ics", "<d:getetag>\"1\"</d:getetag><cal:calendar-data>${esc(ICS).replace(">", "&gt;")}</cal:calendar-data>") + simGone("/dav/c0/r2.ics") + simGone("/dav/c0/r2.ics")),
        "<?xml version=\"1.0\"?><d:error xmlns:d=\"DAV:\"><d:valid-sync-token/></d:error>",
    )
}
