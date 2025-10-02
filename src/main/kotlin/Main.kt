import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.http.*
import java.util.regex.Pattern

data class EntityResponse(
    val start_index: Int,
    val end_index: Int,
    val entity: String
)

class SimpleNerModel {
    private val volumePattern = Pattern.compile("(\\d+[,.]?\\d*)\\s*(л|мл|г|кг|шт|%|мг)")
    private val percentPattern = Pattern.compile("(\\d+[,.]?\\d*)%")

    fun predict(text: String): List<EntityResponse> {
        if (text.isBlank()) return emptyList()

        val entities = mutableListOf<EntityResponse>()

        // Поиск VOLUME и PERCENT
        val volumeMatcher = volumePattern.matcher(text)
        while (volumeMatcher.find()) {
            val start = volumeMatcher.start()
            val end = volumeMatcher.end()
            val value = volumeMatcher.group()

            val entityType = if (value.contains("%")) "B-PERCENT" else "B-VOLUME"
            entities.add(EntityResponse(start, end, entityType))
        }

        // Поиск PERCENT отдельно
        val percentMatcher = percentPattern.matcher(text)
        while (percentMatcher.find()) {
            val start = percentMatcher.start()
            val end = percentMatcher.end()

            if (entities.none { it.start_index == start }) {
                entities.add(EntityResponse(start, end, "B-PERCENT"))
            }
        }

        // Простая эвристика для TYPE (первое слово)
        val words = text.split("\\s+".toRegex())
        if (words.isNotEmpty()) {
            val firstWord = words[0]
            val start = text.indexOf(firstWord)
            if (start >= 0 && entities.none { it.start_index == start }) {
                entities.add(EntityResponse(start, start + firstWord.length, "B-TYPE"))
            }
        }

        return entities.sortedBy { it.start_index }
    }
}

fun main() {
    println("🚀 Запуск X5 NER сервиса...")
    println("📡 Порт: 8080")

    val model = SimpleNerModel()

    embeddedServer(Netty, port = 8080, host = "0.0.0.0") {
        routing {
            get("/") {
                val html = """
                    <!DOCTYPE html>
                    <html>
                    <head>
                        <title>X5 NER Service</title>
                        <meta charset="UTF-8">
                        <style>
                            body { font-family: Arial, sans-serif; margin: 40px; }
                            input, button { padding: 10px; margin: 5px; }
                            pre { background: #f5f5f5; padding: 10px; }
                        </style>
                    </head>
                    <body>
                        <h1>X5 NER Service 🛒</h1>
                        
                        <h3>Тестирование сервиса:</h3>
                        <input type="text" id="queryInput" value="молоко 2.5%" size="40">
                        <button onclick="testService()">Тестировать API</button>
                        
                        <h4>Быстрые примеры:</h4>
                        <button onclick="setExample('молоко 2.5%')">молоко 2.5%</button>
                        <button onclick="setExample('кола 1л пепси')">кола 1л пепси</button>
                        <button onclick="setExample('хлеб 500г')">хлеб 500г</button>
                        <button onclick="setExample('йогурт 3.2% 200г')">йогурт 3.2% 200г</button>
                        
                        <div id="result" style="margin-top: 20px;"></div>
                        
                        <script>
                            function setExample(text) {
                                document.getElementById('queryInput').value = text;
                            }
                            
                            async function testService() {
                                const input = document.getElementById('queryInput').value;
                                const resultDiv = document.getElementById('result');
                                resultDiv.innerHTML = '<p>Отправка запроса...</p>';
                                
                                try {
                                    const response = await fetch('/api/predict', {
                                        method: 'POST',
                                        headers: {
                                            'Content-Type': 'application/json',
                                        },
                                        body: JSON.stringify({ input: input })
                                    });
                                    
                                    if (!response.ok) {
                                        throw new Error('HTTP error! status: ' + response.status);
                                    }
                                    
                                    const data = await response.json();
                                    resultDiv.innerHTML = 
                                        '<h4>Результат для "' + input + '":</h4>' +
                                        '<pre>' + JSON.stringify(data, null, 2) + '</pre>' +
                                        '<p>Найдено сущностей: ' + data.length + '</p>';
                                    
                                } catch (error) {
                                    resultDiv.innerHTML = 
                                        '<h4 style="color: red;">Ошибка:</h4>' +
                                        '<p>' + error.message + '</p>' +
                                        '<p>Проверьте консоль сервера для деталей</p>';
                                    console.error('Error:', error);
                                }
                            }
                        </script>
                    </body>
                    </html>
                """.trimIndent()
                call.respondText(html, ContentType.Text.Html)
            }

            post("/api/predict") {
                try {
                    println("=== НОВЫЙ ЗАПРОС ===")

                    // Ручной парсинг JSON - самый надежный способ
                    val jsonText = call.receiveText()
                    println("📨 Получен JSON: $jsonText")

                    // Простой парсинг: ищем "input":"значение"
                    if (!jsonText.contains("\"input\":")) {
                        throw IllegalArgumentException("Неверный формат JSON")
                    }

                    val inputStart = jsonText.indexOf("\"input\":\"") + 9
                    val inputEnd = jsonText.indexOf("\"", inputStart)

                    if (inputStart < 9 || inputEnd < 0) {
                        throw IllegalArgumentException("Не могу найти input в JSON")
                    }

                    val input = jsonText.substring(inputStart, inputEnd)
                    println("📝 Текст запроса: '$input'")

                    if (input.isBlank()) {
                        println("⚠️ Пустой запрос")
                        call.respondText("[]", ContentType.Application.Json)
                        return@post
                    }

                    val predictions = model.predict(input)
                    println("✅ Найдено сущностей: ${predictions.size}")

                    // Ручная сериализация в JSON
                    val jsonResponse = if (predictions.isEmpty()) {
                        "[]"
                    } else {
                        predictions.joinToString(
                            ", ",
                            "[",
                            "]"
                        ) { entity ->
                            "{\"start_index\":${entity.start_index},\"end_index\":${entity.end_index},\"entity\":\"${entity.entity}\"}"
                        }
                    }

                    println("📤 Отправляем ответ: $jsonResponse")
                    call.respondText(jsonResponse, ContentType.Application.Json)

                } catch (e: Exception) {
                    println("❌ Ошибка: ${e.message}")
                    call.respondText("[]", ContentType.Application.Json)
                }
            }

            get("/health") {
                call.respondText("""{"status":"OK","service":"X5 NER"}""", ContentType.Application.Json)
            }

            get("/test") {
                // Простой тестовый endpoint
                val testData = listOf(
                    EntityResponse(0, 6, "B-TYPE"),
                    EntityResponse(7, 11, "B-PERCENT")
                )

                val jsonResponse = testData.joinToString(
                    ", ",
                    "[",
                    "]"
                ) { entity ->
                    "{\"start_index\":${entity.start_index},\"end_index\":${entity.end_index},\"entity\":\"${entity.entity}\"}"
                }

                call.respondText(jsonResponse, ContentType.Application.Json)
            }
        }
    }.start(wait = true)
}