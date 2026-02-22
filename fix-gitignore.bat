@echo off
cd /d d:\Workspace\Java-Projects\RateLimiter

echo [1/5] Current Git Status:
git status

echo.
echo [2/5] Removing /target directories from Git cache...
git rm -r --cached gateway-service/target order-service/target user-service/target

echo.
echo [3/5] Git Status after removal:
git status

echo.
echo [4/5] Committing changes...
git commit -m "Remove /target directories from Git tracking"

echo.
echo [5/5] Final Git Status:
git status

echo.
echo [6/6] Verifying .gitignore is effective:
git check-ignore -v gateway-service/target order-service/target user-service/target

echo.
echo Done! Target folders are now properly ignored by Git.
pause
