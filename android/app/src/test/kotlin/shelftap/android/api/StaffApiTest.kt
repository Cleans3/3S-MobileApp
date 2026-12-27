package shelftap.android.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/** The paths and bodies of the staff calls, as server/API.md names them. */
class StaffApiTest {
    @Test
    fun deskCallsUseTheContractsPathsAndBodies() = runBlocking {
        ApiHarness().use { h ->
            val api = Net.retrofit(h.server.url("/").let { Net.baseClient(it, emptyList(), listOf(okhttp3.ConnectionSpec.CLEARTEXT)) }, h.server.url("/"))
                .create(StaffApi::class.java)

            h.enqueue(200, """{"copy":null,"titleId":"t1","title":"Dune","authors":["H"],"isbn":"9780441172719","coverUrl":null}""")
            assertNull(api.lookup("9780441172719").copy)
            assertEquals("GET /api/desk/lookup?code=9780441172719", h.server.takeRequest().requestLine.substringBeforeLast(' '))

            h.enqueue(200, """{"copyId":"c1","titleId":"t1","barcode":"ST-000123","tagId":"E004","shelf":null,"status":"LENDABLE","onLoan":false,"held":false}""")
            assertEquals("ST-000123", api.createCopy("t1", NewCopyRequest("E004")).barcode)
            h.server.takeRequest().let {
                assertEquals("/api/titles/t1/copies", it.url.encodedPath)
                assertEquals("""{"tagId":"E004"}""", it.body?.utf8()) // no barcode and no null: the server makes the barcode
            }

            h.enqueue(200, """{"copyId":"c1","titleId":"t1","barcode":"b","tagId":"E004","shelf":"A-02","status":"LENDABLE","onLoan":false,"held":false}""")
            api.tagCopy("c1", CopyTagRequest("E004", replace = true))
            h.server.takeRequest().let {
                assertEquals("PUT /api/copies/c1/tag", it.requestLine.substringBeforeLast(' '))
                assertEquals("""{"tagId":"E004","replace":true}""", it.body?.utf8())
            }

            // The server requires `subjects` (TitleInput @NotNull): a book with none sends an empty list, never no field.
            h.enqueue(201, """{"titleId":"t2","isbn":"9780441172719","title":"Dune","authors":["H"],"subjects":[],"coverUrl":null,"copiesAvailable":0,"copiesTotal":0}""")
            api.createTitle(NewTitleRequest("9780441172719", "Dune", listOf("H"), emptyList()))
            h.server.takeRequest().let {
                assertEquals("/api/titles", it.url.encodedPath)
                assertEquals("""{"isbn":"9780441172719","title":"Dune","authors":["H"],"subjects":[]}""", it.body?.utf8())
            }

            h.enqueue(200, """{"copyId":"c1","title":"Dune","coverUrl":null,"barcode":"b","onLoan":true}""")
            api.exitCheck(CodeRequest("E004"))
            h.server.takeRequest().let {
                assertEquals("/api/desk/exit-check", it.url.encodedPath)
                assertEquals("""{"code":"E004"}""", it.body?.utf8())
            }
        }
    }
}
