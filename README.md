# AI InterviewMate

Mock technical interviews with AI-generated questions, answer evaluation, follow-up questions and a final performance report.

## Stack

React (Vite) · Spring Boot 3 (Java 17+) · H2 file database · JWT authentication · Google Gemini API · Browser Web Speech API (voice input)

## Requirements

- JDK 17 or newer
- Maven 3.8+
- Node.js 18+
- A Gemini API key from Google AI Studio (free-tier availability and limits depend on the account, model and region)

## Configure Gemini on Windows

Open PowerShell and run this command once, replacing the value with your own key:

```powershell
[Environment]::SetEnvironmentVariable('GEMINI_API_KEY', 'YOUR_REAL_GEMINI_KEY', 'User')
```

Close and reopen VS Code after saving the variable. In a new PowerShell terminal, verify it without printing the key:

```powershell
if ($env:GEMINI_API_KEY) { 'GEMINI KEY FOUND' } else { 'GEMINI KEY MISSING' }
```

If the key is saved but the current terminal does not see it, load it into that terminal:

```powershell
$env:GEMINI_API_KEY = [Environment]::GetEnvironmentVariable('GEMINI_API_KEY', 'User')
```

The default model is `gemini-3.8-flash`. You can override it with the `GEMINI_MODEL` environment variable if needed.

## Run the backend

From the project root:

```powershell
cd backend
mvn spring-boot:run
```

Backend API: http://localhost:3001

Question generation has a built-in local fallback. If Gemini is slow, unavailable, or the key/model has an API issue, InterviewMate still creates a set of topic-based practice questions instead of leaving the preparation screen waiting indefinitely. AI answer evaluation and final report generation still require a working Gemini API connection.

## Run the frontend

Open a second terminal from the project root:

```powershell
cd client
npm install
npm run dev
```

Open http://localhost:5173 in Chrome or Edge. Keep both terminals running.

## Data

H2 database files are stored in `backend/data/`. Do not delete this folder if you want to retain local interview history.

## Security

- Never commit your Gemini API key to GitHub.
- Keep secrets in environment variables, not in source files.
- The default JWT secret is for local development only. Set a long random `JWT_SECRET` before deployment.

## Frontend updates

- Refreshed responsive dashboard with a purple/indigo color theme and clearer layout.
- Added a profile menu with View profile, Edit profile and Log out actions.
- Profile page displays the account name, email and account ID; name and email can be edited.
- Profile updates are saved through the authenticated `/api/profile` endpoint.
