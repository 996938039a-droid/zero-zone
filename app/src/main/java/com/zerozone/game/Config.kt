package com.zerozone.game

// The anon key is a public client key. The database tables are locked down (RLS, no policies),
// so it can only call the `game` function, which enforces every rule server-side.
object Config {
    const val FUNCTION_URL = "https://gmjsplxyksunzdkjxkjs.supabase.co/functions/v1/game"
    const val ANON_KEY =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImdtanNwbHh5a3N1bnpka2p4a2pzIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTc1NTYzOTQsImV4cCI6MjExMzEzMjM5NH0.UvX5fyoCmpvhvgaURWf-S0w7v_VLjOf4F2qVYKnJga0"
}
